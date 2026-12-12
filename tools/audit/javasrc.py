#!/usr/bin/env python3
"""极简 Java 源码索引：给两个审计脚本共用，避免两处各写一份词法器。

只做四件事，够用就停：

1. 去掉注释（保留换行，行号不失真）；字符串/字符字面量原样留着——判断「谁会读这份资源」
   需要看字面量本身。
2. 抓出每个字符串字面量：值、行号、以及**它位于哪个调用的实参里**（`getResourceAsStream(...)`
   与 `firstMatching(maps, "prefix-", ".tiny")` 的区别就在这里）。
3. 抓出类路径读取调用（`getResource` / `getResourceAsStream` / `getResources`）的实参表达式。
4. 抓出 `static final String NAME = "..."` 常量，用于「常量拼接」这一形态。

设计口径与 `hidden_audit.py` 一致：**注释里的提及不算读者**。javadoc 里写「这里读 libs/maps/...」
在运行期一个字节都读不到，那正是这类缺陷的伪装。
"""

from __future__ import annotations

import dataclasses
import re

# 类路径读取：只有这几个方法能把 jar 条目变成字节流。
CLASS_RESOURCE_CALLS = {"getResource", "getResourceAsStream", "getResources", "getResourceOrThrow"}

# 文件系统读取：命中了也**不能**算「读到了 jar 里的那一份」，两份是不同的资源。
FILESYSTEM_CALLS = {
    "Path.of", "Paths.get", "File", "resolve", "firstMatching", "newInputStream", "readAllBytes",
    "readString", "readAllLines", "lines", "list", "walk", "exists", "isRegularFile", "of",
}

_STRING_RE = re.compile(r'"((?:\\.|[^"\\])*)"')
_CHAR_RE = re.compile(r"'(?:\\.|[^'\\])'")
_CONST_RE = re.compile(
    r"(?:^|[;\s{])((?:public|protected|private)\s+)?(?:static\s+)?(?:final\s+)?String\s+"
    r"([A-Za-z_$][\w$]*)\s*=\s*((?:\"(?:\\.|[^\"\\])*\")(?:\s*\+\s*\"(?:\\.|[^\"\\])*\")*)\s*;"
)
_GETRES_CALL_RE = re.compile(r"\b(getResourceAsStream|getResource|getResources|getResourceOrThrow)\s*\(")
_IDENT_BEFORE_RE = re.compile(r"([A-Za-z_$][\w$.]*)\s*$")


@dataclasses.dataclass(frozen=True)
class Literal:
    """一个字符串字面量。`call` 是它所在实参列表归属的调用名（取不到时为空串），
    `statement` 是它所在的整条语句（去注释后的原文，用来判断「这条语句在拼一个名字」）。"""

    value: str
    line: int
    call: str
    statement: str


@dataclasses.dataclass(frozen=True)
class ClassResourceCall:
    """一次 `getResource*` 调用：`arg` 是去掉最外层括号的实参原文。"""

    name: str
    arg: str
    line: int
    receiver: str


@dataclasses.dataclass(frozen=True)
class Constant:
    """`static final String NAME = "literal"`（初值只认字面量拼接）。"""

    name: str
    value: str
    line: int


@dataclasses.dataclass
class JavaFile:
    path: str
    code: str                      # 注释已去掉，字符串原样
    literals: list[Literal]
    class_resource_calls: list[ClassResourceCall]
    constants: list[Constant]
    assignments: dict[str, str]    # 局部变量名 → 右值表达式（同名后者胜，用于把 getResource(变量) 展开一层）

    def los(self, offset: int) -> int:
        return self.code.count("\n", 0, offset) + 1


def strip_comments(source: str) -> str:
    """去掉 // 与 /* */ 注释，**保留被删掉的换行数**，行号才对得上原文。"""
    out: list[str] = []
    i = 0
    n = len(source)
    while i < n:
        ch = source[i]
        if source.startswith("//", i):
            end = source.find("\n", i)
            if end < 0:
                break
            i = end
            continue
        if source.startswith("/*", i):
            end = source.find("*/", i + 2)
            if end < 0:
                out.append("\n" * source.count("\n", i))
                break
            chunk = source[i:end + 2]
            out.append("\n" * chunk.count("\n"))
            i = end + 2
            continue
        if ch == '"':
            j = i + 1
            while j < n:
                if source[j] == "\\":
                    j += 2
                    continue
                if source[j] == '"':
                    j += 1
                    break
                j += 1
            out.append(source[i:j])
            i = j
            continue
        if ch == "'":
            j = i + 1
            while j < n:
                if source[j] == "\\":
                    j += 2
                    continue
                if source[j] == "'":
                    j += 1
                    break
                j += 1
            out.append(source[i:j])
            i = j
            continue
        out.append(ch)
        i += 1
    return "".join(out)


def strip_literals(code: str) -> str:
    """把字符串/字符字面量的内容抹成空格：统计标识符引用时，日志里提到名字不算引用。"""
    return _CHAR_RE.sub("''", _STRING_RE.sub('""', code))


def _enclosing_call(code: str, offset: int) -> str:
    """从字面量位置往回找它所在实参列表的调用名；找不到返回空串。"""
    depth = 0
    i = offset - 1
    while i >= 0:
        ch = code[i]
        if ch == ")":
            depth += 1
        elif ch == "(":
            if depth == 0:
                match = _IDENT_BEFORE_RE.search(code[max(0, i - 80):i])
                return match.group(1) if match else ""
            depth -= 1
        elif ch in ";{}" and depth == 0:
            return ""
        i -= 1
    return ""


def _matching_paren(code: str, open_index: int) -> int:
    depth = 0
    i = open_index
    while i < len(code):
        ch = code[i]
        if ch == '"':  # 跳过字符串里的括号
            i += 1
            while i < len(code):
                if code[i] == "\\":
                    i += 2
                    continue
                if code[i] == '"':
                    break
                i += 1
        elif ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                return i
        i += 1
    return len(code)


def _statement(code: str, offset: int, limit: int = 400) -> str:
    """取字面量所在的那条语句（到最近的 ; { } 为界），用于看「这一句是不是在拼资源名」。"""
    start = offset
    while start > 0 and code[start - 1] not in ";{}":
        start -= 1
    end = offset
    while end < len(code) and code[end] not in ";{}":
        end += 1
    return code[max(start, offset - limit):min(end, offset + limit)].strip()


_ASSIGN_RE = re.compile(
    r"(?:^|[\s;{])(?:final\s+)?(?:String\s+)?([A-Za-z_$][\w$]*)\s*=(?!=)\s*([^;\n]{1,240});"
)


def parse(path: str, source: str) -> JavaFile:
    code = strip_comments(source)
    literals = [
        Literal(
            value=match.group(1),
            line=code.count("\n", 0, match.start()) + 1,
            call=_enclosing_call(code, match.start()),
            statement=_statement(code, match.start()),
        )
        for match in _STRING_RE.finditer(code)
    ]
    calls: list[ClassResourceCall] = []
    for match in _GETRES_CALL_RE.finditer(code):
        open_index = match.end() - 1
        close_index = _matching_paren(code, open_index)
        receiver = code[max(0, match.start() - 40):match.start()].strip()
        calls.append(
            ClassResourceCall(
                name=match.group(1),
                arg=code[open_index + 1:close_index].strip(),
                line=code.count("\n", 0, match.start()) + 1,
                receiver=receiver,
            )
        )
    constants: list[Constant] = []
    for match in _CONST_RE.finditer(code):
        raw = match.group(3)
        # `findall` 有捕获组时返回的是组内容（**不含引号**），再切一刀就会吃掉首尾字符。
        value = "".join(_STRING_RE.findall(raw))
        constants.append(
            Constant(
                name=match.group(2),
                value=value,
                line=code.count("\n", 0, match.start()) + 1,
            )
        )
    assignments: dict[str, str] = {}
    for match in _ASSIGN_RE.finditer(code):
        assignments[match.group(1)] = match.group(2).strip()
    return JavaFile(path=path, code=code, literals=literals,
                    class_resource_calls=calls, constants=constants,
                    assignments=assignments)


def split_plus(expression: str) -> list[str]:
    """按顶层 `+` 切分（不切开括号内的三元/方法调用）。"""
    parts: list[str] = []
    depth = 0
    current: list[str] = []
    in_string = False
    i = 0
    while i < len(expression):
        ch = expression[i]
        if in_string:
            current.append(ch)
            if ch == "\\" and i + 1 < len(expression):
                current.append(expression[i + 1])
                i += 2
                continue
            if ch == '"':
                in_string = False
            i += 1
            continue
        if ch == '"':
            in_string = True
        elif ch in "([{":
            depth += 1
        elif ch in ")]}":
            depth -= 1
        elif ch == "+" and depth == 0:
            parts.append("".join(current))
            current = []
            i += 1
            continue
        current.append(ch)
        i += 1
    parts.append("".join(current))
    return [part.strip() for part in parts]


def substitute_constants(expression: str, constants: dict[str, str]) -> str:
    """把常量名换成它的值（带引号）。后面按「是不是字面量段」判断静态前缀。"""
    if not constants:
        return expression
    names = sorted(constants, key=len, reverse=True)
    pattern = re.compile(r"\b(" + "|".join(re.escape(name) for name in names) + r")\b")

    def repl(match: re.Match[str]) -> str:
        return '"' + constants[match.group(1)] + '"'

    return pattern.sub(repl, expression)


def _simple(name: str) -> str:
    """`out.resolve` → `resolve`，`List.of` → `of`：判调用形态只看方法名。"""
    return name.rsplit(".", 1)[-1]


def is_class_resource_call(name: str) -> bool:
    return _simple(name) in CLASS_RESOURCE_CALLS


def is_filesystem_call(name: str) -> bool:
    return _simple(name) in FILESYSTEM_CALLS


def static_prefix(expression: str) -> tuple[str, bool]:
    """返回（前导静态字面量拼出来的字符串, 后面是否还有动态部分）。

    `"/symtab/" + file` → (`/symtab/`, True)；`"/semantic/shape/" + v + "/" + f + ".json"`
    → (`/semantic/shape/`, True)；纯字面量 → (整串, False)。
    """
    parts = split_plus(expression)
    prefix = ""
    dynamic = False
    for index, part in enumerate(parts):
        is_literal = len(part) >= 2 and part.startswith('"') and part.endswith('"') and part.count('"') == 2
        if not is_literal:
            dynamic = True
            break
        prefix += part[1:-1]
        if index == len(parts) - 1:
            dynamic = False
    return prefix, dynamic
