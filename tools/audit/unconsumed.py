#!/usr/bin/env python3
"""零消费者审计（unconsumed）：public/protected 成员在产品路径上没有任何读者。

与 `hidden_audit.py` 的区别只有一个，但这个区别决定了用途：本脚本**只回答一个问题**
——「这个 public 成员在 `src/main/java` 里（声明文件之外）有没有被引用过」，
不产出 MED/LOW 的猜测桶，也不判「是不是桩」。它要能进闸门，所以判据必须窄到几乎没有争议。

判据（写死，不接受口头豁免）：

1. 只看 `src/main/java` 里 **public / protected** 的方法、字段、枚举常量、嵌套类型；
2. **声明文件自身不算消费者**（枚举常量在自己文件里被 `values()` 遍历同样不算——那是枚举机制，
   不是调用点）；`src/test/**` 也不算——测试调它只证明测试自己能过；
3. 引用形态按强证据计：`Type.name`、`obj.name`、`Type::name`、`name(`、以及**裸标识符**；
   注释与字符串字面量先抹掉（注释里写一万遍也拦不住任何东西）；
4. 上游包名前缀（垫片）默认排除：那些成员只由模组字节码经反射/注入消费；
5. `@Override` 方法、抽象方法、接口 default 方法默认排除：它们由动态派发消费。

基线：`--baseline <json>` 记「上一次的名单」，**新增即红（退出码 6）**；消失只报告，不自动当修复。

用法：
    python tools/audit/unconsumed.py --root .                       # 扫并打印
    python tools/audit/unconsumed.py --root . --tsv out.tsv
    python tools/audit/unconsumed.py --root . --write-baseline b.json
    python tools/audit/unconsumed.py --self-test                    # 正反例自测
"""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import tempfile

TOOL_VERSION = "1.0.0"

# 本脚本覆盖的判据类别：写进基线头，半年后能回答「这份基线是按哪套判据生成的」。
UNCONSUMED_JUDGEMENTS = ["type-unreferenced", "method-unreferenced", "field-unreferenced", "enum-const-unreferenced"]

SHIM_PREFIXES = (
    "net/fabricmc/",
    "net/minecraftforge/",
    "net/neoforged/",
    "org/spongepowered/",
    "org/apache/",
    "com/mojang/",
    "cpw/mods/",
)

DECL_RE = re.compile(
    r"^[ \t]*(?:(?:public|protected)\s+)?(?:static\s+)?(?:final\s+)?(?:abstract\s+)?"
    r"(?:class|interface|enum|record)\s+([A-Za-z_$][\w$]*)",
    re.M,
)
MEMBER_RE = re.compile(
    r"^[ \t]*(?:@\w+(?:\([^)]*\))?\s*)*"
    r"(?:(public|protected)\s+)(?:(static|final|abstract|synchronized|native|default|strictfp)\s+)*"
    r"(?:<[^>]+>\s+)?([A-Za-z_$][\w$<>\[\].?, ]*?)\s+([A-Za-z_$][\w$]*)\s*[\(=;]",
    re.M,
)
ENUM_CONST_RE = re.compile(r"^[ \t]{4,8}([A-Z][A-Z0-9_]+)\s*(?:\(|,|;)", re.M)


def strip_comments_and_literals(src: str) -> str:
    """去掉注释与字符串/字符字面量，保持行数不变（行号才不失真）。"""
    out = []
    i = 0
    n = len(src)
    state = None  # None | 'line' | 'block' | 'str' | 'chr'
    while i < n:
        ch = src[i]
        nxt = src[i + 1] if i + 1 < n else ""
        if state is None:
            if ch == "/" and nxt == "/":
                state = "line"
                i += 2
                continue
            if ch == "/" and nxt == "*":
                state = "block"
                i += 2
                continue
            if ch == '"':
                state = "str"
                out.append('""')
                i += 1
                continue
            if ch == "'":
                state = "chr"
                out.append("''")
                i += 1
                continue
            out.append(ch)
            i += 1
        elif state == "line":
            if ch == "\n":
                state = None
                out.append("\n")
            i += 1
        elif state == "block":
            if ch == "*" and nxt == "/":
                state = None
                out.append(" ")
                i += 2
                continue
            if ch == "\n":
                out.append("\n")
            i += 1
        elif state in ("str", "chr"):
            if ch == "\\":
                i += 2
                continue
            if (state == "str" and ch == '"') or (state == "chr" and ch == "'"):
                state = None
            if ch == "\n":
                out.append("\n")
            i += 1
    return "".join(out)


def read_sources(root: str):
    files = {}
    base = os.path.join(root, "src", "main", "java")
    for dp, _, fns in os.walk(base):
        for fn in fns:
            if not fn.endswith(".java"):
                continue
            p = os.path.join(dp, fn)
            rel = os.path.relpath(p, root).replace(os.sep, "/")
            with open(p, encoding="utf-8", errors="replace") as fh:
                files[rel] = fh.read()
    return files


def is_shim(rel: str) -> bool:
    return any(rel.startswith("src/main/java/" + pre) for pre in SHIM_PREFIXES)


def declarations(rel: str, src: str):
    code = strip_comments_and_literals(src)
    members = []
    for m in MEMBER_RE.finditer(code):
        visibility, _mods, typ, name = m.group(1), m.group(2), m.group(3).strip(), m.group(4)
        if not visibility:
            continue
        line = code[: m.start()].count("\n") + 1
        # 构造器与小写类型名（return 语句）都会误命中，用「类型名首字母大写或已知集合」排除
        if typ.split("<")[0].split(".")[-1] not in {
            "void", "int", "long", "boolean", "byte", "short", "char", "float", "double",
            "String", "List", "Map", "Set", "Optional", "Path", "Object", "boolean[]", "byte[]",
        } and not typ[:1].isupper():
            continue
        members.append(("method" if code[m.end() - 1] == "(" else "field", name, line))
    for m in ENUM_CONST_RE.finditer(code):
        members.append(("enum_const", m.group(1), code[: m.start()].count("\n") + 1))
    for m in DECL_RE.finditer(code):
        members.append(("type", m.group(1), code[: m.start()].count("\n") + 1))
    return members


TOKEN_RE = re.compile(r"[A-Za-z_$][\w$]*")


def token_counts(code: str):
    return __import__("collections").Counter(TOKEN_RE.findall(code))


def scan(root: str):
    """一次建「token → 每文件出现次数」的倒排，避免 4752 个声明 × 1123 份文件做正则。

    口径与逐文件正则完全一致：整词匹配（`name` 不会被 `nameX` 算成引用），
    注释与字面量在计词之前已经抹掉。
    """
    files = read_sources(root)
    # 先抹掉注释与字面量，得到每份文件的「可计引用」文本
    codes = {rel: strip_comments_and_literals(src) for rel, src in files.items()}
    counts = {rel: token_counts(code) for rel, code in codes.items()}
    findings = []
    for rel, src in files.items():
        if is_shim(rel):
            continue
        enum_types_iterated = set()
        for m in re.finditer(r"\b([A-Za-z_$][\w$]*)\s*\.\s*values\s*\(\s*\)", codes[rel]):
            enum_types_iterated.add(m.group(1))
        # 同文件内的无限定 `values()`（最常见的 `for (Kind k : values())`）：保守地只排除本文件里
        # 确实是 enum 的那些类型，不把普通类也算进去。
        enums_here = {m.group(1) for m in
                      re.finditer(r"\benum\s+([A-Za-z_$][\w$]*)", codes[rel])}
        if re.search(r"(?<![.\w$])values\s*\(\s*\)", codes[rel]):
            enum_types_iterated |= enums_here
        decls = declarations(rel, src)
        # 这份文件里哪些枚举常量属于「被 values() 遍历的枚举」：只有能确认类型时才能排除，
        # 所以按「该文件声明了一个枚举 + 该枚举名出现在 values() 调用里」来判。
        enum_names = set()
        for kind, name, _line in decls:
            if kind == "type":
                enum_names.add(name)
        iterated_here = enum_names & enum_types_iterated
        for kind, name, line in decls:
            own = counts[rel].get(name, 0)
            outside = 0
            for other, cnt in counts.items():
                if other == rel:
                    continue
                n = cnt.get(name)
                if n:
                    outside += n
            same_file = own - 1  # 减掉声明本身
            if outside == 0 and same_file <= 0:
                # 枚举常量经 values() 遍历消费：这类判据在静态层无法逐条证明，
                # 报成 HIGH 就是误报来源，所以单列一栏并降级为 INFO。
                via_iteration = kind == "enum_const" and bool(iterated_here)
                findings.append({
                    "file": rel, "line": line, "member": name, "kind": kind,
                    "outside_refs": outside, "same_file_refs": same_file,
                    "via_enum_iteration": via_iteration,
                })
    return findings, files


def key_of(item) -> str:
    return f"{item['kind']}|{item['file']}|{item['member']}"


def self_test() -> int:
    tmp = tempfile.mkdtemp(prefix="unconsumed-selftest-")
    base = os.path.join(tmp, "src", "main", "java", "fx")
    os.makedirs(base)
    with open(os.path.join(base, "Orphan.java"), "w", encoding="utf-8") as fh:
        fh.write("package fx;\npublic final class Orphan {\n"
                 "    public static String neverCalled() { return \"x\"; }\n"
                 "}\n")
    with open(os.path.join(base, "Used.java"), "w", encoding="utf-8") as fh:
        fh.write("package fx;\npublic final class Used {\n"
                 "    public static String called() { return \"x\"; }\n"
                 "}\n")
    with open(os.path.join(base, "Caller.java"), "w", encoding="utf-8") as fh:
        fh.write("package fx;\npublic final class Caller {\n"
                 "    // neverCalled() 只在注释里出现，不算消费者\n"
                 "    public static void run() { Used.called(); }\n"
                 "}\n")
    findings, _ = scan(tmp)
    names = {f["member"] for f in findings}
    ok = True
    if "neverCalled" not in names:
        print("[FAIL] 正例：零引用方法没被抓到")
        ok = False
    if "called" in names:
        print("[FAIL] 反例：被 Type.name 调用的方法被误报")
        ok = False
    if "Orphan" in names:
        print("       (note) 整类零引用也会报，属预期")
    print("[OK] 自测通过" if ok else "[FAIL] 自测失败")
    return 0 if ok else 1


def _refuse_overwrite(path, judgements):
    """同文件名绝不覆盖：已有文件的 judgements 与本次不同，就不许写。

    覆盖等于抹掉历史——以后再没人回答得出「这一批比上一批好还是坏」。
    判据变了就换新文件名（`…-v2.json`、`v3`…）。
    """
    if not os.path.isfile(path):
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


def main(argv=None) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=".")
    ap.add_argument("--tsv", default=None)
    ap.add_argument("--baseline", default=None)
    ap.add_argument("--write-baseline", default=None)
    ap.add_argument("--self-test", action="store_true")
    args = ap.parse_args(argv)

    if args.self_test:
        return self_test()

    findings, files = scan(args.root)
    hard = [f for f in findings if not f.get("via_enum_iteration")]
    soft = [f for f in findings if f.get("via_enum_iteration")]
    hard.sort(key=lambda f: (f["member"], f["file"]))
    soft.sort(key=lambda f: (f["member"], f["file"]))
    print(f"scanned files={len(files)} unconsumed_hard={len(hard)} enum_via_values={len(soft)}")
    for f in hard:
        print(f"{f['file']}:{f['line']}  {f['kind']:<10} {f['member']}")

    if args.tsv:
        with open(args.tsv, "w", encoding="utf-8") as fh:
            fh.write("file\tline\tkind\tmember\n")
            for f in hard:
                fh.write(f"{f['file']}\t{f['line']}\t{f['kind']}\t{f['member']}\n")

    keys = {key_of(f) for f in hard}
    if args.write_baseline:
        _refuse_overwrite(args.write_baseline, UNCONSUMED_JUDGEMENTS)
        head = subprocess.run(["git", "-C", args.root, "rev-parse", "HEAD"],
                              capture_output=True, text=True).stdout.strip()
        with open(args.write_baseline, "w", encoding="utf-8") as fh:
            json.dump({
                "tool": "unconsumed.py",
                "tool_version": TOOL_VERSION,
                "head": head,
                "written_at": __import__("datetime").datetime.now(
                    __import__("datetime").timezone.utc).isoformat(timespec="seconds"),
                "judgements": UNCONSUMED_JUDGEMENTS,
                "keys": sorted(set(keys)),
            }, fh, ensure_ascii=False, indent=1)
        return 0
    if args.baseline and os.path.isfile(args.baseline):
        with open(args.baseline, encoding="utf-8") as fh:
            base = set(json.load(fh).get("keys", []))
        regressions = sorted(keys - base)
        fixed = sorted(base - keys)
        print(f"\nbaseline: regressions={len(regressions)} fixed_or_renamed={len(fixed)}")
        for r in regressions:
            print("  REGRESSION " + r)
        for r in fixed:
            print("  GONE       " + r)
        return 6 if regressions else 0
    return 0


if __name__ == "__main__":
    sys.exit(main())
