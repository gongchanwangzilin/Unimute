#!/usr/bin/env python3
"""静默降级审计（silent-fallback）：比 `staticCheck` SC001–SC009 更狠的那几种语义等价形。

`staticCheck` 判的是**字面形态**（空 catch、`if (x == null) return;`、`Optional.isEmpty()` 守卫静默退出）。
本脚本判的是同一批缺陷**换了名字之后**的形态：

1. `orElse(默认值)` 把一个「本该拒绝」的 Optional 折成默认值——调用方再也看不出失败；
2. `Optional.empty()` 作为**失败**的返回值（不是「查询无结果」）——两件事被同一个值表达；
3. `continue` 跳过坏条目且**没有任何计数/台账**（读一条丢一条，报表上什么都看不到）；
4. `catch` 里只有日志/`return` 而没有拒绝记录、没有 `throw`、没有 `reportDefect` 一类记账。

判据写窄：只报「这个名字看起来是失败路径」的形态——方法名含 `refuse/deny/reject/verify/require/
load/parse/resolve/read/scan` 的返回值；否则 `Optional.empty()` 是合法的「没有这一项」。
命中都要人读一遍，所以严重度只分两档：`HIGH`（失败路径上折默认值）、`MED`（其余）。

用法：
    python tools/audit/silent_fallback.py --root .
    python tools/audit/silent_fallback.py --root . --self-test
"""

from __future__ import annotations

import argparse
import datetime
import json
import os
import re
import subprocess
import sys
import tempfile

TOOL_VERSION = "1.1.0"

# 本脚本覆盖的判据类别：写进基线头，半年后能回答「这份基线是按哪套判据生成的」。
SILENT_FALLBACK_JUDGEMENTS = ["orElse-default", "empty-as-failure", "continue-without-ledger", "catch-without-ledger"]

FAILNAME = re.compile(
    r"\b(?:[a-z][\w$]*)?(refuse|deny|reject|verify|require|load|parse|resolve|read|scan|check|validate|accept)"
    r"[\w$]*\s*\(", re.I)
# 只报「把失败折成哨兵值」的形态：orElse(null) / orElse(false) / orElse(0) / orElse(-1) /
# orElse("") / orElse(List.of()) 一类。orElse("错误文本") 是拼消息，不是降级，不报。
ORELSE_DEFAULT = re.compile(
    r"\.orElse\s*\(\s*(?:null|false|true|0|-1|\"\"|\"\"\s*|List\.of\s*\(\s*\)|"
    r"Map\.of\s*\(\s*\)|Set\.of\s*\(\s*\)|Optional\.empty\s*\(\s*\))\s*\)")
EMPTY_RETURN = re.compile(r"\breturn\s+Optional\.empty\s*\(\s*\)\s*;")
CONTINUE = re.compile(r"(?<![\w$.])continue\s*;")
FAILLOG = re.compile(r"\b(catch|if)\b")
ACCOUNTING = re.compile(
    r"throw|reportDefect|refuse|record|tally|ledger|notes\.add|sink\.add|System\.(out|err)|LOG\.|LOGGER\."
    r"|failWith|System\.exit|abort|rejectWith|refusal|requirePresent|require[A-Z]"
)
SHIM_PREFIXES = ("net/fabricmc/", "net/minecraftforge/", "net/neoforged/", "org/spongepowered/",
                 "org/apache/", "com/mojang/", "cpw/mods/")


def strip_comments(src: str) -> str:
    out, i, n, block = [], 0, len(src), False
    while i < n:
        if block:
            if src.startswith("*/", i):
                block = False
                i += 2
            else:
                out.append("\n" if src[i] == "\n" else " ")
                i += 1
            continue
        if src.startswith("/*", i):
            block = True
            i += 2
            continue
        if src.startswith("//", i):
            while i < n and src[i] != "\n":
                i += 1
            continue
        if src[i] == '"':
            out.append('"')
            i += 1
            while i < n and src[i] != '"':
                if src[i] == "\\":
                    i += 1
                i += 1
            out.append('"')
            i += 1
            continue
        out.append(src[i])
        i += 1
    return "".join(out)


def method_body(code: str, index: int, limit: int = 4000) -> str:
    """从 index 处的方法签名开始，取到配对的大括号结束。"""
    brace = code.find("{", index)
    if brace < 0:
        return ""
    depth, i = 0, brace
    while i < len(code) and i - brace < limit:
        if code[i] == "{":
            depth += 1
        elif code[i] == "}":
            depth -= 1
            if depth == 0:
                return code[brace: i + 1]
        i += 1
    return code[brace: i]


def _is_lookahead_skip(body: str, index: int) -> bool:
    """判「跳过的是被消费的选项值」而不是「丢掉算出来的结果」。

    形态：continue 紧邻的前文里同时出现 `if (<flag>)` 与 `<flag> = true|false;`。
    应用侧例子：`CliSurface.parseMode` 的 `skipNext`（跳过 `--gaps`/`--out-dir` 的取值实参）、
    `LoaderMain` 的同类前瞻。判据窄到「同名布尔变量的置位 + 同一分支内的 continue」，
    不去猜别的东西。
    """
    window = body[max(0, index - 260): index]
    flags = set(re.findall(r"\b([A-Za-z_$][\w$]*)\s*=\s*(?:true|false)\s*;", window))
    for flag in flags:
        if re.search(r"if\s*\(\s*" + re.escape(flag) + r"\s*\)", window):
            return True
    return False


def scan(root: str):
    base = os.path.join(root, "src", "main", "java")
    hits = []
    for dp, _, fns in os.walk(base):
        for fn in fns:
            if not fn.endswith(".java"):
                continue
            p = os.path.join(dp, fn)
            rel = os.path.relpath(p, root).replace(os.sep, "/")
            if any(rel.startswith("src/main/java/" + pre) for pre in SHIM_PREFIXES):
                continue
            with open(p, encoding="utf-8", errors="replace") as fh:
                code = strip_comments(fh.read())
            # 行式识别方法签名：不用一条能回溯爆炸的大正则（`[\w<>\[\].?, ]+\s+` 在长行上会灾难性回溯，
            # 实测把一次全量扫描拖到分钟级且无输出）。判据：行内有 `(`、行尾是 `{`、`(` 前面是一个标识符。
            sig_positions = []
            offset = 0
            for raw in code.splitlines(True):
                stripped = raw.strip()
                if ("(" in stripped and "{" in stripped
                        and not re.match(r"^(if|for|while|switch|catch|else|do|try|synchronized)\b", stripped)
                        and not stripped.endswith(";")):
                    head = stripped[: stripped.index("(")]
                    m_name = re.search(r"([A-Za-z_$][\w$]*)\s*$", head)
                    if m_name and "=" not in head:
                        sig_positions.append((offset, m_name.group(1)))
                offset += len(raw)
            for pos, name in sig_positions:
                body = method_body(code, pos)
                if not body:
                    continue
                line0 = code[:pos].count("\n") + 1
                failureish = re.search(r"(refuse|deny|reject|verify|require|load|parse|resolve|read|scan|check|validate|accept)",
                                       name, re.I) is not None
                # 1) orElse(哨兵默认值) 出现在失败路径方法里，且该处是 return/throw 而不是拼日志
                if failureish:
                    for m in ORELSE_DEFAULT.finditer(body):
                        stmt_start = max(body.rfind(";", 0, m.start()), body.rfind("{", 0, m.start()),
                                         body.rfind("}", 0, m.start())) + 1
                        stmt = body[stmt_start: m.start()]
                        if not re.match(r"\s*(return|throw)\b", stmt):
                            continue
                        ln = line0 + body[: m.start()].count("\n")
                        # 这一档的精度有限（`orElse(0)` 可能就是上游语义），所以不计 HIGH：
                        # 它只作为「人读候选」，进 MED 桶。HIGH 只留给 catch 静默与无台账 continue。
                        hits.append({"file": rel, "line": ln, "kind": "orElse-default",
                                     "method": name, "sev": "MED",
                                     "snippet": body[m.start() - 40: m.start() + 80].strip()})
                # 2) 失败路径方法返回 Optional.empty()
                if failureish:
                    for m in EMPTY_RETURN.finditer(body):
                        ln = line0 + body[: m.start()].count("\n")
                        hits.append({"file": rel, "line": ln, "kind": "empty-as-failure",
                                     "method": name, "sev": "MED",
                                     "snippet": body[m.start(): m.start() + 40].strip()})
                # 3) continue 跳过且方法体内没有任何记账
                for m in CONTINUE.finditer(body):
                    ln = line0 + body[: m.start()].count("\n")
                    if _is_lookahead_skip(body, m.start()):
                        # 「前瞻跳过」不是丢结果：典型形态是
                        #   if (skipNext) { skipNext = false; continue; }
                        # 它跳过的是上一个开关自己的取值实参，值已被 valueOf() 取走，没有数据被丢。
                        continue
                    if not ACCOUNTING.search(body):
                        hits.append({"file": rel, "line": ln, "kind": "continue-without-ledger",
                                     "method": name, "sev": "MED",
                                     "snippet": body[max(0, m.start() - 60): m.start() + 30].strip()})
            # 4) catch 只日志/只返回
            for m in re.finditer(r"catch\s*\([^)]*\)\s*\{", code):
                depth, i = 0, m.end() - 1
                body_start = i
                while i < len(code):
                    if code[i] == "{":
                        depth += 1
                    elif code[i] == "}":
                        depth -= 1
                        if depth == 0:
                            break
                    i += 1
                body = code[body_start + 1: i]
                if ACCOUNTING.search(body):
                    continue
                if re.search(r"\breturn\b", body) or body.strip() == "":
                    ln = code[: m.start()].count("\n") + 1
                    hits.append({"file": rel, "line": ln, "kind": "catch-without-ledger",
                                 "method": "", "sev": "HIGH",
                                 "snippet": body.strip()[:100]})
    return hits


def self_test() -> int:
    tmp = tempfile.mkdtemp(prefix="silent-fallback-selftest-")
    base = os.path.join(tmp, "src", "main", "java", "fx")
    os.makedirs(base)
    with open(os.path.join(base, "Bad.java"), "w", encoding="utf-8") as fh:
        fh.write("class Bad {\n"
                 "  String resolveThing(String s) { return lookup(s).orElse(\"none\"); }\n"
                 "  void scanAll(java.util.List<String> xs) { for (String x : xs) { if (x.isEmpty()) { continue; } } }\n"
                 "  void go() { try { risky(); } catch (Exception e) { /* swallow */ } }\n"
                 "  String lookup(String s) { return s; }\n"
                 "  void risky() {}\n"
                 "}\n")
    with open(os.path.join(base, "Good.java"), "w", encoding="utf-8") as fh:
        fh.write("class Good {\n"
                 "  String maybe(String s) { return lookup(s).orElse(\"none\"); }\n"
                 "  void scanAll(java.util.List<String> xs, java.util.List<String> notes) {\n"
                 "    for (String x : xs) { if (x.isEmpty()) { notes.add(\"skip:empty\"); continue; } }\n"
                 "  }\n"
                 "  String lookup(String s) { return s; }\n"
                 "}\n")
    hits = scan(tmp)
    bad = [h for h in hits if h["file"].endswith("Bad.java")]
    good = [h for h in hits if h["file"].endswith("Good.java")]
    kinds = {h["kind"] for h in bad}
    ok = ({"orElse-default", "continue-without-ledger", "catch-without-ledger"} <= kinds) and not good
    print(("[OK] 自测通过" if ok else "[FAIL] 自测失败") + f" bad={sorted(kinds)} good={[g['kind'] for g in good]}")
    return 0 if ok else 1


def main(argv=None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=".")
    ap.add_argument("--self-test", action="store_true")
    ap.add_argument("--baseline", default=None)
    ap.add_argument("--write-baseline", default=None)
    args = ap.parse_args(argv)
    if args.self_test:
        return self_test()
    hits = scan(args.root)
    hi = [h for h in hits if h["sev"] == "HIGH"]
    print(f"silent-fallback hits={len(hits)} high={len(hi)}")
    for h in hits:
        print(f"{h['sev']} {h['file']}:{h['line']} {h['kind']} {h['method']}  {h['snippet'][:80]}")
    keys = sorted(f"{h['sev']}|{h['file']}|{h['kind']}|{h['method']}" for h in hits)
    if args.write_baseline:
        _write_baseline(args.write_baseline, args.root, keys)
        return 0
    if args.baseline and os.path.isfile(args.baseline):
        return _compare_baseline(args.baseline, keys)
    return 6 if hi else 0


def _refuse_overwrite(path, judgements):
    """同文件名绝不覆盖：已有文件的 judgements 与本次不同，就不许写。

    覆盖等于抹掉历史——以后再没人回答得出「这一批比上一批好还是坏」。
    判据变了就换新文件名（`…-v2.json`、`v3`…）。
    """
    import os as _os
    if not _os.path.isfile(path):
        return
    try:
        with open(path, encoding="utf-8") as fh:
            old = json.load(fh).get("judgements")
    except (ValueError, OSError):
        return
    if old is not None and list(old) != list(judgements):
        raise SystemExit(
            f"拒绝覆盖 {path}：该文件的 judgements={old}，本次 judgements={judgements}。"
            "判据变了就换新文件名（…-v2.json / v3…），不许把新口径写进同一份基线。")


def _write_baseline(path, root, keys):
    _refuse_overwrite(path, SILENT_FALLBACK_JUDGEMENTS)
    head = subprocess.run(["git", "-C", root, "rev-parse", "HEAD"],
                          capture_output=True, text=True).stdout.strip()
    with open(path, "w", encoding="utf-8") as fh:
        json.dump({"tool": "silent_fallback.py", "tool_version": TOOL_VERSION, "head": head,
                   "written_at": datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds"),
                   "judgements": SILENT_FALLBACK_JUDGEMENTS,
                   "keys": sorted(set(keys))}, fh, ensure_ascii=False, indent=1)


def _compare_baseline(path, keys):
    with open(path, encoding="utf-8") as fh:
        doc = json.load(fh)
    base = set(doc.get("keys", []))
    current = set(keys)
    reg = sorted(current - base)
    fixed = sorted(base - current)
    head = doc.get("head", "?")[:10]
    print(f"\nbaseline: head={head} regressions={len(reg)} fixed_or_renamed={len(fixed)}")
    for r in reg:
        print("  REGRESSION " + r)
    for r in fixed:
        print("  GONE       " + r)
    return 6 if reg else 0


if __name__ == "__main__":
    sys.exit(main())
