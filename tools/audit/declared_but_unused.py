#!/usr/bin/env python3
"""定义了但没人消费的常量审计（declared-but-unused auditor）。

与 `shipped_but_unread.py` 是同一族缺陷的两侧：
- 前者看「打包时加了、运行时没人读」的资源；
- 这里看「代码里定义了、产品里没人用」的常量。

判据（与 hidden_audit.py 同口径，注释与字符串字面量里的提及**不算引用**）：

1. 扫 `src/main/java` 与 `src/test/java` 的标识符引用，注释与字面量先抹掉；
2. `static final` 字段与 `enum` 常量各自算一条，**声明那一行本身不算引用**；
3. 只在 `src/test` 里出现过 → `TEST_ONLY`（测试在用、产品没用），与「零引用」分开报；
4. 名字出现在字符串字面量里 → 反射/序列化载体，按设计不报（这一条是排除项，不是豁免）；
5. 上游包名前缀的兼容垫片（`net/fabricmc/**`、`net/minecraftforge/**`、`org/spongepowered/**`、
   `org/apache/**`）默认跳过：它们只由模组字节码经反射/注入消费，仓内直接调用反而是缺陷。

用法：
    python tools/audit/declared_but_unused.py
    python tools/audit/declared_but_unused.py --tsv handoffs/audit-declared-unused.tsv
    python tools/audit/declared_but_unused.py --include-shims --kind enum
"""

from __future__ import annotations

import argparse
import dataclasses
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import javasrc  # noqa: E402
from shipped_but_unread import layer_of  # noqa: E402

TOOL_VERSION = "0.1.0"

SHIM_PREFIXES = (
    "net/fabricmc/", "net/minecraftforge/", "org/spongepowered/", "org/apache/",
)
SKIP_NAMES = {"serialVersionUID", "serialPersistentFields", "INSTANCE"}

_MODIFIERS = r"(?:(?:public|protected|private|static|final|transient|volatile)\s+)+"
_FIELD_RE = re.compile(
    _MODIFIERS + r"([A-Za-z_$][\w$.]*(?:<[^;{}]*?>)?(?:\[\])*)\s+([A-Za-z_$][\w$]*)\s*(?:=|;)"
)
_ENUM_RE = re.compile(r"\benum\s+([A-Za-z_$][\w$]*)\s*(?:implements[^{]*)?\{")
# 引用计数要认所有标识符：`static final Set<String> reported` 与 `REPORTED` 一样算引用，
# 只认大写名会把 camelCase 的常量整批误报成零引用。
_IDENT_RE = re.compile(r"\b[A-Za-z_$][\w$]*\b")


@dataclasses.dataclass(frozen=True)
class Declaration:
    name: str
    kind: str        # field / enum-constant
    file: str
    line: int
    snippet: str
    owner: str = ""  # enum-constant 所属枚举名


def _top_level_split(body: str, separator: str) -> list[str]:
    parts: list[str] = []
    depth = 0
    current: list[str] = []
    for ch in body:
        if ch in "([{":
            depth += 1
        elif ch in ")]}":
            depth -= 1
        if ch == separator and depth == 0:
            parts.append("".join(current))
            current = []
            continue
        current.append(ch)
    parts.append("".join(current))
    return parts


def _enum_constants(file: javasrc.JavaFile) -> list[Declaration]:
    declarations: list[Declaration] = []
    for match in _ENUM_RE.finditer(file.code):
        open_index = match.end() - 1
        depth = 0
        end = len(file.code)
        for index in range(open_index, len(file.code)):
            ch = file.code[index]
            if ch == "{":
                depth += 1
            elif ch == "}":
                depth -= 1
                if depth == 0:
                    end = index
                    break
        body = file.code[open_index + 1:end]
        head = _top_level_split(body, ";")[0]
        for item in _top_level_split(head, ","):
            stripped = item.strip()
            if not stripped:
                continue
            identifier = re.match(r"([A-Za-z_$][\w$]*)", stripped)
            if not identifier:
                continue
            offset = file.code.find(stripped, open_index)
            line = file.code.count("\n", 0, max(offset, 0)) + 1
            declarations.append(Declaration(identifier.group(1), "enum-constant", file.path, line,
                                            stripped.split("\n")[0][:160], match.group(1)))
    return declarations


def _fields(file: javasrc.JavaFile) -> list[Declaration]:
    declarations: list[Declaration] = []
    for match in _FIELD_RE.finditer(file.code):
        modifiers = match.group(0)[:match.start(2) - match.start(1)]
        if "static" not in modifiers or "final" not in modifiers:
            continue
        name = match.group(2)
        line = file.code.count("\n", 0, match.start(2)) + 1
        snippet = match.group(0).replace("\n", " ").strip()
        declarations.append(Declaration(name, "field", file.path, line, snippet[:160]))
    return declarations


def _sources(root: str) -> tuple[list[javasrc.JavaFile], list[javasrc.JavaFile]]:
    product: list[javasrc.JavaFile] = []
    tests: list[javasrc.JavaFile] = []
    for bucket, relative in (("product", ("src", "main", "java")), ("test", ("src", "test", "java"))):
        base = os.path.join(root, *relative)
        if not os.path.isdir(base):
            continue
        for current, _dirs, files in os.walk(base):
            for file_name in sorted(files):
                if not file_name.endswith(".java"):
                    continue
                absolute = os.path.join(current, file_name)
                try:
                    with open(absolute, "r", encoding="utf-8", errors="replace") as handle:
                        source = handle.read()
                except OSError:
                    continue
                path = os.path.relpath(absolute, root).replace("\\", "/")
                parsed = javasrc.parse(path, source)
                (product if bucket == "product" else tests).append(parsed)
    return product, tests


def main() -> int:
    parser = argparse.ArgumentParser(description="定义了但产品里没人消费的常量")
    parser.add_argument("--root", default=os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..")))
    parser.add_argument("--tsv", default="")
    parser.add_argument("--kind", choices=("all", "field", "enum"), default="all")
    parser.add_argument("--include-shims", action="store_true")
    parser.add_argument("--version", action="store_true")
    args = parser.parse_args()

    if args.version:
        print("declared_but_unused " + TOOL_VERSION)
        return 0

    root = os.path.abspath(args.root)
    product, tests = _sources(root)

    # 引用计数：注释与字面量都先抹掉，日志和 javadoc 里写到名字不算「有人用」。
    occurrences: dict[str, list[tuple[str, int]]] = {}
    literal_names: set[str] = set()
    for file in product + tests:
        idents_only = javasrc.strip_literals(file.code)
        for match in _IDENT_RE.finditer(idents_only):
            line = idents_only.count("\n", 0, match.start()) + 1
            occurrences.setdefault(match.group(0), []).append((file.path, line))
        for literal in file.literals:
            for token in _IDENT_RE.findall(literal.value):
                literal_names.add(token)

    declared: list[Declaration] = []
    for file in product:
        declared.extend(_fields(file))
        declared.extend(_enum_constants(file))

    # 枚举常量可能只经 `values()` 遍历消费（解析器按名字找模式、启动步骤按 values() 匹配日志行）：
    # 这种「常量本身零引用」不是没人消费，只有**声明它的枚举从不被枚举**时才算死。
    enumerated: set[str] = set()
    for file in product:
        code = javasrc.strip_literals(file.code)
        enumerated.update(re.findall(r"\b([A-Za-z_$][\w$]*)\.values\(\)", code))
        enumerated.update(re.findall(r"\b([A-Za-z_$][\w$]*)\.valueOf\(", code))
        enumerated.update(re.findall(r"allOf\(\s*([A-Za-z_$][\w$]*)\.class", code))
        # 枚举自己内部调用 `values()` / `valueOf(...)`（不带类名）也算被遍历：
        # `LocalsCapture.of(name)` 就是靠遍历 values() 把注解里的枚举名解析成模式。
        if re.search(r"(?<![.\w$])values\(\)", code) or re.search(r"(?<![.\w$])valueOf\(", code):
            for enum_match in _ENUM_RE.finditer(code):
                enumerated.add(enum_match.group(1))

    rows: list[tuple[str, Declaration, str, str]] = []
    for declaration in declared:
        if declaration.name in SKIP_NAMES:
            continue
        if args.kind != "all" and not (
            (args.kind == "field" and declaration.kind == "field")
            or (args.kind == "enum" and declaration.kind == "enum-constant")
        ):
            continue
        relative = declaration.file
        if not args.include_shims and relative.startswith("src/main/java/"):
            stripped = relative[len("src/main/java/"):]
            if stripped.startswith(SHIM_PREFIXES):
                continue
        if declaration.name in literal_names:
            continue
        hits = occurrences.get(declaration.name, [])
        outside = [(path, line) for path, line in hits if (path, line) != (declaration.file, declaration.line)]
        tests_only = [hit for hit in outside if hit[0].startswith("src/test/")]
        product_hits = [hit for hit in outside if hit[0].startswith("src/main/")]

        if product_hits:
            continue
        if declaration.owner and declaration.owner in enumerated:
            rows.append(("LOW", declaration, "INDIRECT",
                         "所属枚举 %s 被 values()/valueOf() 遍历消费（本名零显式引用），需人工确认它真的会被用到"
                         % declaration.owner))
        elif tests_only:
            rows.append(("MEDIUM", declaration, "TEST_ONLY",
                         "只在测试里被引用（%s），产品里零引用" % tests_only[0][0]))
        else:
            rows.append(("HIGH" if declaration.kind == "field" else "MEDIUM", declaration, "UNUSED",
                         "全仓零引用（注释与字面量不计）"))

    order = {"HIGH": 0, "MEDIUM": 1, "LOW": 2}
    rows.sort(key=lambda row: (order[row[0]], row[1].file, row[1].line))

    header = ["严重度", "文件:行", "形态", "证据原文", "建议修法", "归属层"]
    lines = ["\t".join(header)]
    for severity, declaration, form, why in rows:
        fix = ("接进产品路径，或删掉；两轮内没人消费的按能力红处理"
               if form == "UNUSED" else "产品里接一个消费点；只给测试用的常量不该占据产品面")
        lines.append("\t".join([
            severity,
            "%s:%d" % (declaration.file, declaration.line),
            "%s/%s" % (declaration.kind, form),
            "%s ｜ %s" % (why, declaration.snippet),
            fix,
            layer_of(declaration.file),
        ]))

    text = "\n".join(lines) + "\n"
    if args.tsv:
        target = args.tsv if os.path.isabs(args.tsv) else os.path.join(os.getcwd(), args.tsv)
        os.makedirs(os.path.dirname(target), exist_ok=True)
        with open(target, "w", encoding="utf-8", newline="\n") as handle:
            handle.write(text)
        print("TSV: %s rows=%d" % (target, len(lines) - 1))
    else:
        sys.stdout.write(text)

    high = sum(1 for severity, _d, _f, _w in rows if severity == "HIGH")
    test_only = sum(1 for _s, _d, form, _w in rows if form == "TEST_ONLY")
    print("DECLARED_AUDIT root=%s declared=%d findings=%d HIGH=%d TEST_ONLY=%d"
          % (root, len(declared), len(rows), high, test_only))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
