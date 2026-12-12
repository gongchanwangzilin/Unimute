#!/usr/bin/env python3
"""码表 ↔ 产出点双向对账（code-producer）。

两向都要查，缺一就是一栏假绿：

- **登记了但没人产出**：`docs/refusal-codes.json` 里的码，在 `src/main/java` 里除码表文件
  （`failure/CodeLabels.java`、`failure/CapabilityGapCodes.java`）之外找不到任何产出点
  ——没有 `Code.X`，也没有同名字符串字面量。这类码承诺了一条产品里走不到的拒绝路径。
- **产出了但没登记**：产品里抛出的码不在 `docs/refusal-codes.json` 里。按码聚合的报表会把它们
  算成「其它」，一条真实拒绝就此消失。

判据（写死）：

1. 产出点 = **码表文件之外**出现 `Code.<NAME>` 或字符串字面量 `"<NAME>"`；
2. 只出现在注释 / javadoc 里**不算产出**（注释里写一万遍也不会有人抛）；
3. 登记在 `EventCodes` / `LedgerCodes` 一类**事件码表**里的不算拒绝码，本脚本按 `refusal-codes.json`
   的口径判，未登记清单会因此包含事件码——报告里单独标「疑似事件码」；
4. 结果为两栏 + 一栏计数，退出码 6 = 出现任一栏非空（可进闸门）。

用法：
    python tools/audit/code_producer.py --root .
    python tools/audit/code_producer.py --root . --json out.json
    python tools/audit/code_producer.py --self-test
"""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import datetime

TOOL_VERSION = "1.0.0"

# 本脚本覆盖的判据类别：写进基线头，半年后能回答「这份基线是按哪套判据生成的」。
CODE_PRODUCER_JUDGEMENTS = ["registered-without-producer", "unregistered-literal", "registered-but-bare-literal"]
import re
import sys
import tempfile

TABLE_FILES = ("failure/CodeLabels.java", "failure/CapabilityGapCodes.java")


def strip_comments(src: str) -> str:
    out = []
    i, n, block = 0, len(src), False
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
        out.append(src[i])
        i += 1
    return "".join(out)


def load_codes(root: str):
    path = os.path.join(root, "docs", "refusal-codes.json")
    if not os.path.isfile(path):
        raise SystemExit(f"找不到码表：{path}")
    with open(path, "rb") as fh:
        return json.loads(fh.read().decode("utf-8-sig"))


def collect(root: str):
    base = os.path.join(root, "src", "main", "java")
    files = {}
    for dp, _, fns in os.walk(base):
        for fn in fns:
            if fn.endswith(".java"):
                p = os.path.join(dp, fn)
                rel = os.path.relpath(p, root).replace(os.sep, "/")
                with open(p, encoding="utf-8", errors="replace") as fh:
                    files[rel] = strip_comments(fh.read())
    return files


def scan(root: str):
    doc = load_codes(root)
    codes = [e["code"] for e in doc["entries"]]
    files = collect(root)
    producers = {c: [] for c in codes}
    bare = {c: [] for c in codes}
    unregistered = []
    code_re = {c: (re.compile(r"\bCode\." + re.escape(c) + r"\b"), '"' + c + '"') for c in codes}
    for rel, text in files.items():
        if any(rel.endswith(t) for t in TABLE_FILES):
            continue
        for c, (const_re, lit) in code_re.items():
            if const_re.search(text) or lit in text:
                producers[c].append(rel)
            if lit in text:
                bare[c].append((rel, text[: text.index(lit)].count("\n") + 1))
        # 未登记：形如 new Draft("XXX_CODE"...) / refuse("...")
        for m in re.finditer(r'"(?:[A-Z][A-Z0-9_]{5,})"', text):
            value = m.group(0)[1:-1]
            if value not in codes and (value.endswith("_UNSUPPORTED") or value.endswith("_MISSING")
                                       or value.endswith("_INVALID") or value.endswith("_REFUSED")
                                       or "DEFECT" in value):
                line = text[: m.start()].count("\n") + 1
                unregistered.append({"code": value, "file": rel, "line": line})
    registered_only = [c for c, spots in producers.items() if not spots]
    # 第三栏：码已登记，但产出点写的是同值字符串字面量（SC009 的形态：登记与产出分处两地）
    bare_literal = {c: spots for c, spots in bare.items() if spots}
    return registered_only, unregistered, len(codes), bare_literal


def self_test() -> int:
    tmp = tempfile.mkdtemp(prefix="code-producer-selftest-")
    os.makedirs(os.path.join(tmp, "docs"))
    os.makedirs(os.path.join(tmp, "src", "main", "java", "fx"))
    os.makedirs(os.path.join(tmp, "src", "main", "java", "failure"))
    with open(os.path.join(tmp, "docs", "refusal-codes.json"), "w", encoding="utf-8") as fh:
        json.dump({"entries": [
            {"code": "PRODUCED_CODE"}, {"code": "ONLY_COMMENTED"}, {"code": "TABLE_ONLY"},
        ]}, fh)
    with open(os.path.join(tmp, "src/main/java/fx/Use.java"), "w", encoding="utf-8") as fh:
        fh.write("class Use { void f() { fail(Code.PRODUCED_CODE); } }\n"
                 "// ONLY_COMMENTED 只在注释里\n")
    with open(os.path.join(tmp, "src/main/java/failure/CodeLabels.java"), "w", encoding="utf-8") as fh:
        fh.write('class CodeLabels { Object a = Code.TABLE_ONLY; }\n')
    with open(os.path.join(tmp, "src/main/java/fx/Orphan.java"), "w", encoding="utf-8") as fh:
        fh.write('class Orphan { String s = "SOMETHING_UNSUPPORTED"; }\n')
    reg_only, unreg, total, _bare = scan(tmp)
    ok = True
    if set(reg_only) != {"ONLY_COMMENTED", "TABLE_ONLY"}:
        print(f"[FAIL] 登记无产出集合不对：{reg_only}")
        ok = False
    if [u["code"] for u in unreg] != ["SOMETHING_UNSUPPORTED"]:
        print(f"[FAIL] 未登记码集合不对：{unreg}")
        ok = False
    print("[OK] 自测通过" if ok else "[FAIL] 自测失败")
    return 0 if ok else 1


def main(argv=None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=".")
    ap.add_argument("--json", default=None)
    ap.add_argument("--self-test", action="store_true")
    ap.add_argument("--baseline", default=None)
    ap.add_argument("--write-baseline", default=None)
    args = ap.parse_args(argv)
    if args.self_test:
        return self_test()

    reg_only, unreg, total, bare_literal = scan(args.root)
    print(f"codes={total} registered_without_producer={len(reg_only)} unregistered_literals={len(unreg)}"
          f" registered_written_as_bare_literal={len(bare_literal)}"
          f" sites={sum(len(v) for v in bare_literal.values())}")
    for c, spots in sorted(bare_literal.items(), key=lambda kv: -len(kv[1]))[:5]:
        print(f"  BARE-LITERAL {c}: {len(spots)} 处，首处 {spots[0][0]}:{spots[0][1]}")
    for c in reg_only:
        print("  REGISTERED-ONLY " + c)
    for u in unreg:
        print(f"  UNREGISTERED {u['file']}:{u['line']} {u['code']}")
    if args.json:
        with open(args.json, "w", encoding="utf-8") as fh:
            json.dump({"registered_only": reg_only, "unregistered": unreg}, fh,
                      ensure_ascii=False, indent=1)
    keys = sorted({("registered_only", c) for c in reg_only}
                  | {("unregistered", u["code"]) for u in unreg}
                  | {("bare_literal", c) for c in bare_literal})
    if args.write_baseline:
        _write_baseline(args.write_baseline, args.root, [list(k) for k in keys])
        return 0
    if args.baseline and os.path.isfile(args.baseline):
        return _compare_baseline(args.baseline, [list(k) for k in keys])
    return 6 if (reg_only or unreg) else 0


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
    _refuse_overwrite(path, CODE_PRODUCER_JUDGEMENTS)
    head = subprocess.run(["git", "-C", root, "rev-parse", "HEAD"],
                          capture_output=True, text=True).stdout.strip()
    with open(path, "w", encoding="utf-8") as fh:
        json.dump({"tool": "code_producer.py", "tool_version": TOOL_VERSION, "head": head,
                   "written_at": datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds"),
                   "judgements": CODE_PRODUCER_JUDGEMENTS,
                   "keys": [list(k) for k in sorted({tuple(k) for k in keys})]}, fh, ensure_ascii=False, indent=1)


def _compare_baseline(path, keys):
    with open(path, encoding="utf-8") as fh:
        base = {tuple(k) for k in json.load(fh).get("keys", [])}
    current = {tuple(k) for k in keys}
    reg = sorted(current - base)
    fixed = sorted(base - current)
    head = json.load(open(path, encoding="utf-8")).get("head", "?")[:10]
    print(f"\nbaseline: head={head} regressions={len(reg)} fixed_or_renamed={len(fixed)}")
    for r in reg:
        print("  REGRESSION " + "/".join(r))
    for r in fixed:
        print("  GONE       " + "/".join(r))
    return 6 if reg else 0


if __name__ == "__main__":
    sys.exit(main())
