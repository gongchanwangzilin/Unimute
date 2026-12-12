#!/usr/bin/env python3
"""测试越界写盘审计（test-outside-temp）：`src/test` 往「用户家目录 / 工作目录 / 仓库内固定路径」写东西。

为什么这是缺陷而不是洁癖：测试写 `~/.unimute/…` 会在开发机上留下状态，下一次运行读到上次的结果，
**同一份测试在两台机器上给出两个结论**；更糟的是它把用户的真实目录当沙箱（仓库既有的
`~/.unimute/cache` 事故就是这么来的）。

判据（写死）：

1. 只看 `src/test/java`；
2. 命中「写操作」才算：`Files.write*`、`Files.createFile`、`Files.copy(…target…)`、`Files.move`、
   `new FileOutputStream`、`FileWriter`、`PrintWriter(File…)`、`mkdirs()`、`createDirectories`；
3. 目标表达式里出现 `System.getProperty("user.home")`、`user.dir`、`.capy`、`.unimute`、
   或从这些根拼出来的 `Path.of(...)` → 命中；
4. `@TempDir` 参数、`Files.createTemp*`、`tempDir` 一类变量不命中（那是正确写法）；
5. 读操作不报（读用户目录里的语料是允许的：`assumeTrue` 跳过即可），只报写。

用法：
    python tools/audit/test_outside_temp.py --root .
    python tools/audit/test_outside_temp.py --root . --self-test
"""

from __future__ import annotations

import argparse
import datetime
import json
import os
import subprocess

TOOL_VERSION = "1.0.0"

# 本脚本覆盖的判据类别：写进基线头，半年后能回答「这份基线是按哪套判据生成的」。
TEST_OUTSIDE_TEMP_JUDGEMENTS = ["test-writes-outside-temp"]
import re
import sys
import tempfile

WRITE_CALLS = re.compile(
    r"\b(Files\.writeString|Files\.write|Files\.newOutputStream|Files\.createFile|"
    r"Files\.createDirectories|Files\.createDirectory|Files\.copy|Files\.move|"
    r"new\s+FileOutputStream|new\s+FileWriter|new\s+PrintWriter|\.mkdirs\s*\(|"
    r"\.createNewFile\s*\(|Files\.delete|Files\.deleteIfExists)\s*\("
)
HOME_MARKS = re.compile(r'System\.getProperty\s*\(\s*"(user\.home|user\.dir)"|\.capy|\.unimute')
TEMP_HINTS = re.compile(r"@TempDir|createTemp(File|Directory|Path)|tempDir|tempDirectory|\btmp\b")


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
        out.append(src[i])
        i += 1
    return "".join(out)


def statement_of(code: str, index: int, limit: int = 300) -> str:
    end = index
    while end < len(code) and code[end] != ";" and (end - index) < limit:
        end += 1
    return code[index:end]


def scan(root: str):
    base = os.path.join(root, "src", "test", "java")
    hits = []
    for dp, _, fns in os.walk(base):
        for fn in fns:
            if not fn.endswith(".java"):
                continue
            p = os.path.join(dp, fn)
            rel = os.path.relpath(p, root).replace(os.sep, "/")
            with open(p, encoding="utf-8", errors="replace") as fh:
                code = strip_comments(fh.read())
            # @TempDir 形参名（`@TempDir Path repository`）：这些标识符本身就是沙箱根，
            # 从它们 resolve 出来的路径一律不算越界——只看名字里有没有 temp 会漏掉 `repository` 这类命名。
            temp_roots = set(re.findall(r"@TempDir\s+(?:final\s+)?[\w.<>]+\s+([A-Za-z_$][\w$]*)", code))
            for m in WRITE_CALLS.finditer(code):
                stmt = statement_of(code, m.start())
                if not HOME_MARKS.search(stmt):
                    continue
                if TEMP_HINTS.search(stmt):
                    continue
                if any(re.search(r"(?<![\w$])" + re.escape(t) + r"\s*\.", stmt) for t in temp_roots):
                    continue
                line = code[: m.start()].count("\n") + 1
                hits.append({"file": rel, "line": line, "call": m.group(1), "stmt": stmt.strip()[:160]})
    return hits


def self_test() -> int:
    tmp = tempfile.mkdtemp(prefix="test-outside-temp-selftest-")
    base = os.path.join(tmp, "src", "test", "java", "fx")
    os.makedirs(base)
    with open(os.path.join(base, "Bad.java"), "w", encoding="utf-8") as fh:
        fh.write("class Bad { void f() throws Exception {\n"
                 "  Files.writeString(Path.of(System.getProperty(\"user.home\"), \".unimute\", \"cache\"), \"x\");\n"
                 "}}\n")
    with open(os.path.join(base, "Good.java"), "w", encoding="utf-8") as fh:
        fh.write("class Good { void f(@TempDir Path dir) throws Exception {\n"
                 "  Files.writeString(dir.resolve(\"a.txt\"), \"x\");\n"
                 "  String s = Files.readString(Path.of(System.getProperty(\"user.home\"), \"corpus\", \"a.jar\"));\n"
                 "}}\n")
    hits = scan(tmp)
    ok = len(hits) == 1 and hits[0]["file"].endswith("Bad.java")
    print(("[OK] 自测通过" if ok else "[FAIL] 自测失败") + f" hits={hits}")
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
    print(f"test-outside-temp hits={len(hits)}")
    for h in hits:
        print(f"{h['file']}:{h['line']}  {h['call']}  {h['stmt']}")
    keys = sorted(f"{h['file']}|{h['call']}" for h in hits)
    if args.write_baseline:
        _write_baseline(args.write_baseline, args.root, keys)
        return 0
    if args.baseline and os.path.isfile(args.baseline):
        return _compare_baseline(args.baseline, keys)
    return 6 if hits else 0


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
    _refuse_overwrite(path, TEST_OUTSIDE_TEMP_JUDGEMENTS)
    head = subprocess.run(["git", "-C", root, "rev-parse", "HEAD"],
                          capture_output=True, text=True).stdout.strip()
    with open(path, "w", encoding="utf-8") as fh:
        json.dump({"tool": "test_outside_temp.py", "tool_version": TOOL_VERSION, "head": head,
                   "written_at": datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds"),
                   "judgements": TEST_OUTSIDE_TEMP_JUDGEMENTS,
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
