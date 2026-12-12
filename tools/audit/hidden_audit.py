#!/usr/bin/env python3
"""隐藏错误审计器（hidden error auditor）。

针对本项目反复出现的「数据承载了但没人消费」这一类静默缺陷：既有 staticCheck（SC001–SC007）
判定的是 catch 空吞、null/Optional 守卫静默退出、sealed 失败分支未消费，从不统计「定义了有没有人用」。
本工具补的正是这一块。

独立实现：不依赖网络、不调用 javac、不写仓库任何文件。分词器剥掉注释与字符串字面量，
所以「只在 javadoc 里被提到」的成员按设计算 0 次引用（这正是 UmIr.Slice#hasUnrecognized 的形态）。

用法见 tools/audit/README.md。
"""

from __future__ import annotations

import argparse
import collections
import dataclasses
import datetime
import json
import os
import re
import subprocess
import sys

TOOL_VERSION = "0.1.0"

KEYWORDS = {
    "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const",
    "continue", "default", "do", "double", "else", "enum", "extends", "final", "finally", "float",
    "for", "goto", "if", "implements", "import", "instanceof", "int", "interface", "long", "native",
    "new", "package", "private", "protected", "public", "return", "short", "static", "strictfp",
    "super", "switch", "synchronized", "this", "throw", "throws", "transient", "try", "void",
    "volatile", "while", "true", "false", "null", "var", "yield", "record", "sealed", "permits",
    "non", "open", "module", "requires", "exports", "opens", "uses", "provides", "to", "with",
}

MODIFIERS = {
    "public", "protected", "private", "static", "final", "abstract", "native", "synchronized",
    "transient", "volatile", "strictfp", "default", "sealed",
}

TYPE_KW = {"class", "interface", "enum", "record"}

# 这些方法名在 JDK / 常见库接口里被动态派发调用；类继承了索引外的类型时，同名方法即使 0 引用
# 也可能是在实现外部接口。用于把命中降级到低置信度，而不是直接删掉。
LIBRARY_OVERRIDE_NAMES = {
    "toString", "equals", "hashCode", "clone", "compareTo", "run", "call", "close", "accept",
    "apply", "test", "get", "iterator", "hasNext", "next", "forEach", "visit", "read", "write",
    "flush", "execute", "filter", "map", "size", "isEmpty", "contains", "getAsBoolean",
    "getAsInt", "getAsLong", "getAsDouble", "getAsString", "unwrap", "isWrapperFor",
    "invoke", "handle", "compare", "thenApply", "compose", "andThen", "deserialize",
    "serialize", "render", "tick", "init", "shutdown", "start", "stop", "charAt", "length",
}

# 「守卫谓词」名字：这类方法存在的唯一理由就是被调用方按它拒绝，0 引用等于判据不存在。
GUARD_PREFIXES = ("has", "is", "can", "should", "needs", "must", "contains", "allows", "accepts",
                  "supports", "requires", "rejects", "denies", "may", "will")


# ---------------------------------------------------------------------------
# 分词
# ---------------------------------------------------------------------------

@dataclasses.dataclass
class Tok:
    kind: str  # id | kw | num | str | chr | op
    text: str
    line: int


def tokenize(src: str):
    """返回 (tokens, comments)。comments 保留原文，供形态 5/6 使用。"""
    toks: list[Tok] = []
    comments: list[tuple[str, int, str]] = []
    i, n, line = 0, len(src), 1
    while i < n:
        c = src[i]
        if c == "\n":
            line += 1
            i += 1
        elif c in " \t\r\f\v":
            i += 1
        elif src.startswith("//", i):
            j = src.find("\n", i)
            j = n if j < 0 else j
            comments.append(("line", line, src[i:j]))
            i = j
        elif src.startswith("/*", i):
            j = src.find("*/", i + 2)
            j = n if j < 0 else j + 2
            text = src[i:j]
            comments.append(("block", line, text))
            line += text.count("\n")
            i = j
        elif src.startswith('"""', i):
            j = src.find('"""', i + 3)
            j = n if j < 0 else j + 3
            text = src[i:j]
            toks.append(Tok("str", '"""', line))
            line += text.count("\n")
            i = j
        elif c in '"\'':
            j = i + 1
            while j < n:
                if src[j] == "\\":
                    j += 2
                    continue
                if src[j] == c:
                    j += 1
                    break
                if src[j] == "\n":
                    break
                j += 1
            toks.append(Tok("str" if c == '"' else "chr", src[i:j], line))
            i = j
        elif c.isalpha() or c in "_$":
            j = i
            while j < n and (src[j].isalnum() or src[j] in "_$"):
                j += 1
            w = src[i:j]
            toks.append(Tok("kw" if w in KEYWORDS else "id", w, line))
            i = j
        elif c.isdigit():
            j = i
            while j < n and (src[j].isalnum() or src[j] in "._"):
                j += 1
            toks.append(Tok("num", src[i:j], line))
            i = j
        else:
            toks.append(Tok("op", c, line))
            i += 1
    return toks, comments


def match_pair(toks: list[Tok], i: int) -> int:
    """toks[i] 是 ( [ { 之一，返回配对闭合符下标；找不到返回 len-1。"""
    opener = toks[i].text
    closer = {"(": ")", "[": "]", "{": "}"}[opener]
    depth = 0
    j = i
    while j < len(toks):
        t = toks[j].text
        if t == opener:
            depth += 1
        elif t == closer:
            depth -= 1
            if depth == 0:
                return j
        j += 1
    return len(toks) - 1


# ---------------------------------------------------------------------------
# 结构解析
# ---------------------------------------------------------------------------

@dataclasses.dataclass
class Member:
    kind: str          # method | field | enum_const
    name: str
    line: int
    tok_index: int
    owner: str
    owner_kind: str
    modifiers: frozenset
    annotations: tuple
    arity: int = 0
    returns_void: bool = False
    static_final: bool = False
    params: tuple = ()          # [(参数类型文本, 参数名)]
    anno_raw: tuple = ()        # 注解原文，如 '@Test(expected = X.class)'
    returns_optional: bool = False
    component: bool = False   # record 组件访问器（隐式实现）
    body_start: int = -1      # 方法体 '{' 的下标
    body_end: int = -1        # 方法体 '}' 的下标
    init_start: int = -1      # 字段初始化表达式起点（'=' 之后）
    init_end: int = -1        # 字段初始化表达式终点（';' 之前）


@dataclasses.dataclass
class TypeDecl:
    name: str
    fqn: str
    kind: str
    line: int
    file: str
    supers: dict
    components: tuple = ()
    annotations: tuple = ()
    public_api: bool = False   # 本类型及其所有外层类型都是 public 时才算对外可见
    methods: list = dataclasses.field(default_factory=list)


@dataclasses.dataclass
class Unit:
    path: str
    rel: str
    package: str
    is_test: bool
    src: str
    lines: list
    toks: list
    comments: list
    types: list
    members: list


def skip_annotation(toks, i, end):
    """toks[i] == '@' 且是注解用法时返回注解结束后的下标；否则原样返回。"""
    j = i + 1
    if j >= end or toks[j].kind != "id":
        return i
    j += 1
    while j + 1 < end and toks[j].text == "." and toks[j + 1].kind == "id":
        j += 2
    if j < end and toks[j].text == "(":
        j = match_pair(toks, j) + 1
    return j


def parse_unit(path: str, rel: str, is_test: bool):
    with open(path, "r", encoding="utf-8", errors="replace") as fh:
        src = fh.read()
    toks, comments = tokenize(src)
    unit = Unit(path=path, rel=rel, package="", is_test=is_test, src=src,
                lines=src.splitlines(), toks=toks, comments=comments, types=[], members=[])

    for i, t in enumerate(toks[:400]):
        if t.text == "package":
            j, parts = i + 1, []
            while j < len(toks) and toks[j].text != ";":
                if toks[j].kind == "id":
                    parts.append(toks[j].text)
                j += 1
            unit.package = ".".join(parts)
            break

    i, n = 0, len(toks)
    while i < n:
        t = toks[i]
        if t.text == "@" and i + 1 < n and toks[i + 1].text == "interface":
            i = parse_type(unit, i, n, unit.package) + 1
            continue
        if t.text in TYPE_KW:
            i = parse_type(unit, i, n, unit.package) + 1
            continue
        i += 1
    return unit


def parse_type(unit: Unit, i: int, end: int, parent: str, annos=(),
               parent_public: bool = True, parent_interface: bool = False) -> int:
    toks = unit.toks
    type_mods = set()
    k = i - 1
    while k >= 0 and toks[k].text in MODIFIERS:
        type_mods.add(toks[k].text)
        k -= 1
    # 接口/注解类型里的嵌套类型没有 public 关键字也是隐式 public（上游 Forge/Mixin 的
    # `IFluidHandler.FluidAction`、`Constant.Condition` 就是这个形态），漏了这条会把
    # 整批垫片 API 从表里抹掉。外层不对外可见时，隐式 public 救不回来。
    own_public = "public" in type_mods or parent_interface
    public_api = own_public and parent_public
    if toks[i].text == "@":
        kind, j = "annotation", i + 2
    else:
        kind, j = toks[i].text, i + 1
    if j >= end or toks[j].kind != "id":
        return i
    name, name_line = toks[j].text, toks[j].line
    j += 1
    fqn = f"{parent}.{name}" if parent else name

    supers = {"extends": [], "implements": [], "permits": []}
    cur, depth, header_end = None, 0, j
    while j < end:
        tx = toks[j].text
        if tx in "(<":
            depth += 1
        elif tx in ")>":
            depth -= 1
        elif tx in ("{", ";"):
            header_end = j
            break
        elif depth == 0 and tx in supers:
            cur = tx
        elif depth == 0 and cur and toks[j].kind == "id":
            supers[cur].append(tx)
        j += 1
    if header_end >= end or toks[header_end].text != "{":
        return header_end
    body_start = header_end
    body_end = match_pair(toks, body_start)

    components = ()
    if kind == "record":
        k = i + 2
        while k < body_start:
            if toks[k].text == "(":
                close = match_pair(toks, k)
                names, d = [], 0
                for m in range(k + 1, close):
                    tx = toks[m].text
                    if tx in "(<[":
                        d += 1
                    elif tx in ")>]":
                        d -= 1
                    elif d == 0 and toks[m].kind == "id" and m + 1 < close \
                            and toks[m + 1].text in (",", ")"):
                        names.append(tx)
                components = tuple(names)
                break
            k += 1

    decl = TypeDecl(name=name, fqn=fqn, kind=kind, line=name_line, file=unit.rel,
                    supers=supers, components=components, annotations=tuple(annos),
                    public_api=public_api)
    unit.types.append(decl)
    scan_body(unit, body_start, body_end, decl)
    return body_end


def scan_body(unit: Unit, bi: int, be: int, owner: TypeDecl):
    toks = unit.toks
    i = bi + 1

    if owner.kind == "enum":
        while i < be and toks[i].text != ";":
            tx = toks[i].text
            if tx == ",":
                i += 1
                continue
            if tx == "@":
                nj = skip_annotation(toks, i, be)
                i = nj if nj != i else i + 1
                continue
            if toks[i].kind == "id":
                unit.members.append(Member(
                    kind="enum_const", name=tx, line=toks[i].line, tok_index=i,
                    owner=owner.fqn, owner_kind="enum",
                    modifiers=frozenset({"public"} if owner.public_api else {"package"}),
                    annotations=()))
                i += 1
                if i < be and toks[i].text == "(":
                    i = match_pair(toks, i) + 1
                if i < be and toks[i].text == "{":
                    i = match_pair(toks, i) + 1
                continue
            i += 1
        if i < be:
            i += 1

    while i < be:
        if toks[i].text == ";":
            i += 1
            continue

        annos = []
        annos_raw = []
        j = i
        while j < be and toks[j].text == "@":
            nxt = j + 1
            if nxt < be and toks[nxt].text == "interface":
                break
            if nxt < be and toks[nxt].kind == "id":
                annos.append("@" + toks[nxt].text)
            nj = skip_annotation(toks, j, be)
            if nj == j:
                break
            annos_raw.append("".join(t.text for t in toks[j:nj]))
            j = nj

        mods = set()
        while j < be:
            tx2 = toks[j].text
            if tx2 in MODIFIERS:
                mods.add(tx2)
                j += 1
            elif tx2 == "non" and j + 2 < be and toks[j + 1].text == "-" and toks[j + 2].text == "sealed":
                mods.add("non-sealed")
                j += 3
            else:
                break

        if j >= be:
            break

        if toks[j].text == "{":
            i = match_pair(toks, j) + 1
            continue
        if toks[j].text == "@" and j + 1 < be and toks[j + 1].text == "interface":
            i = parse_type(unit, j, be, owner.fqn, annos, owner.public_api,
                           owner.kind in ("interface", "annotation")) + 1
            continue
        if toks[j].text in TYPE_KW:
            i = parse_type(unit, j, be, owner.fqn, annos, owner.public_api,
                           owner.kind in ("interface", "annotation")) + 1
            continue

        # 方法 / 字段判定：顶层第一个 ( 或 ; = ,
        k, verdict, pdepth, adepth, guard = j, None, 0, 0, 0
        while k < be and guard < 4000:
            guard += 1
            tk = toks[k].text
            if tk == "(":
                if pdepth == 0:
                    verdict = "method"
                    break
                pdepth += 1
            elif tk == ")":
                pdepth -= 1
            elif tk == "<":
                adepth += 1
            elif tk == ">" and adepth > 0:
                adepth -= 1
            elif tk == "{":
                verdict = "brace"
                break
            elif pdepth == 0 and adepth == 0 and tk in (";", "=", ","):
                verdict = "field"
                break
            elif tk == "}":
                break
            k += 1

        if verdict == "method":
            name_idx = k - 1
            if name_idx >= j and toks[name_idx].kind == "id":
                close = match_pair(toks, k)
                arity = param_count(toks, k, close)
                returns_void = name_idx - 1 >= j and toks[name_idx - 1].text == "void"
                body_k = close + 1
                while body_k < be and toks[body_k].text not in ("{", ";"):
                    body_k += 1
                bstart = bend = -1
                if body_k < be and toks[body_k].text == "{":
                    bstart, bend = body_k, match_pair(toks, body_k)
                ret_optional = any(toks[x].text == "Optional" for x in range(j, max(name_idx - 1, j)))
                unit.members.append(Member(
                    kind="method", name=toks[name_idx].text, line=toks[name_idx].line,
                    tok_index=name_idx, owner=owner.fqn, owner_kind=owner.kind,
                    modifiers=frozenset(mods), annotations=tuple(annos), arity=arity,
                    returns_void=returns_void, body_start=bstart, body_end=bend,
                    returns_optional=ret_optional, params=parse_params(toks, k, close),
                    anno_raw=tuple(annos_raw)))
                i = (bend + 1) if bstart >= 0 else body_k + 1
                continue
            i = k + 1
            continue

        if verdict == "field":
            istart = iend = -1
            if toks[k].text == "=":
                istart, iend = k + 1, stmt_end(toks, k, be)
            for nm, idx in field_names(toks, j, k):
                unit.members.append(Member(
                    kind="field", name=nm, line=toks[idx].line, tok_index=idx,
                    owner=owner.fqn, owner_kind=owner.kind, modifiers=frozenset(mods),
                    annotations=tuple(annos), anno_raw=tuple(annos_raw),
                    static_final=("static" in mods and "final" in mods),
                    init_start=istart, init_end=iend))
            m, depth = k, 0
            while m < be:
                tm = toks[m].text
                if tm in "([{":
                    depth += 1
                elif tm in ")]}":
                    depth -= 1
                    if depth < 0:
                        break
                elif tm == ";" and depth <= 0:
                    break
                m += 1
            i = m + 1
            continue

        if verdict == "brace":
            i = match_pair(toks, k) + 1
            continue

        while i < be and toks[i].text != ";":
            i += 1
        i += 1

    for comp in owner.components:
        unit.members.append(Member(
            kind="method", name=comp, line=owner.line, tok_index=-1, owner=owner.fqn,
            owner_kind="record", modifiers=frozenset({"public"}), annotations=(),
            arity=0, component=True))


def stmt_end(toks, start: int, limit: int) -> int:
    """从 start 起找同层 ';' 的下标（跳过多层括号）。"""
    depth = 0
    k = start
    while k < limit:
        tx = toks[k].text
        if tx in "([{":
            depth += 1
        elif tx in ")]}":
            depth -= 1
            if depth < 0:
                return k
        elif tx == ";" and depth <= 0:
            return k
        k += 1
    return limit


def parse_params(toks, open_idx: int, close_idx: int):
    """[(参数类型文本, 参数名)]，用于判断「收了注解元素却不读它」。"""
    out = []
    depth = 0
    start = open_idx + 1
    for i in range(open_idx + 1, close_idx + 1):
        tx = toks[i].text if i < close_idx else ","
        if tx in "(<[{":
            depth += 1
        elif tx in ")>]}":
            depth -= 1
        elif tx == "," and depth == 0:
            span = [j for j in range(start, i)]
            idents = [j for j in span if toks[j].kind == "id"]
            if idents:
                name_idx = idents[-1]
                type_text = "".join(toks[j].text for j in span if j < name_idx)
                out.append((type_text, toks[name_idx].text))
            start = i + 1
    return tuple(out)


def param_count(toks, open_idx: int, close_idx: int) -> int:
    if close_idx - open_idx <= 1:
        return 0
    depth, count = 0, 1
    for k in range(open_idx + 1, close_idx):
        tx = toks[k].text
        if tx in "(<[{":
            depth += 1
        elif tx in ")>]}":
            depth -= 1
        elif tx == "," and depth == 0:
            count += 1
    return count


def field_names(toks, start: int, stop: int):
    """在 [start, stop] 里找出字段声明名（可能多个：int a, b;）。stop 是终结符下标。"""
    out = []
    adepth = 0
    k = start
    while k < stop:
        tx = toks[k].text
        if tx == "<":
            adepth += 1
        elif tx == ">" and adepth > 0:
            adepth -= 1
        elif adepth == 0 and toks[k].kind == "id" and k > start:
            nxt = k + 1
            while nxt < len(toks) and toks[nxt].text == "[":
                nxt = match_pair(toks, nxt) + 1
            if nxt <= stop and nxt < len(toks) and toks[nxt].text in ("=", ";", ","):
                if toks[k - 1].text not in (".", "*"):
                    out.append((tx, k))
        k += 1
    return out


# ---------------------------------------------------------------------------
# 引用统计
# ---------------------------------------------------------------------------

@dataclasses.dataclass
class FileIndex:
    rel: str
    is_test: bool
    positions: dict   # name -> [(line, refkind)]


def classify_refs(unit: Unit) -> FileIndex:
    """把编译单元里所有标识符出现点分类。

    qualified  : 前面是 '.'      —— `Type.x` / `obj.x`，最硬的消费证据
    methodref  : 前面是 '::'     —— 方法引用
    call       : 后面是 '('      —— 调用（含静态导入后的裸调用）
    switchlabel: 前面是 'case'   —— 枚举常量作 case 标签
    bare       : 其余            —— 可能是同名局部变量，弱证据
    """
    decl_sites = {m.tok_index for m in unit.members if m.tok_index >= 0}
    toks = unit.toks
    for i, t in enumerate(toks):
        if t.text in TYPE_KW and i + 1 < len(toks):
            decl_sites.add(i + 1)
    positions = collections.defaultdict(list)
    for i, t in enumerate(toks):
        if t.kind != "id" or i in decl_sites:
            continue
        prev = toks[i - 1].text if i > 0 else ""
        nxt = toks[i + 1].text if i + 1 < len(toks) else ""
        qualifier = toks[i - 2].text if i >= 2 and prev == "." else None
        if prev == ".":
            kind = "qualified"
        elif prev == "::":
            kind = "methodref"
        elif prev == "case":
            kind = "switchlabel"
        elif nxt == "(":
            kind = "call"
        else:
            kind = "bare"
        positions[t.text].append((t.line, kind, qualifier, i))
    return FileIndex(unit.rel, unit.is_test, dict(positions))


# 成员种类 -> 哪些引用形态算「硬证据」
STRONG = {
    "method": ("qualified", "methodref", "call"),
    # 类型引用通常是裸名（字段/参数/泛型里的类型名），所以任何一种出现都算
    "type": ("qualified", "methodref", "call", "switchlabel", "bare"),
    "field": ("qualified", "methodref"),
    "enum_const": ("qualified", "switchlabel", "call"),
}


def is_write_site(unit: Unit, line: int, name: str) -> bool:
    """该行上的 name 是赋值目标（写）而不是读取。"""
    text = unit.lines[line - 1] if 0 < line <= len(unit.lines) else ""
    pat = re.escape(name) + r"\s*(?:\[[^\]]*\])?\s*(?:[+\-*/%&|^]|<<|>>)?=(?!=)"
    return re.search(pat, text) is not None


# 「只是把它登记起来」的写法：往集合里塞、往数组里摆。这类出现不算「被消费」——
# 一个拒绝码只有在 throw / switch / 判据里出现才算有人真的会抛它。
REGISTRY_CALLEES = {
    "of", "ofEntries", "asList", "add", "addAll", "put", "putIfAbsent", "register", "registered",
    "valueOf", "entry", "copyOf", "singleton", "singletonList", "ofNullable",
}

# `Optional.of(x)` / `Optional.ofNullable(x)` 是把值装进返回值，不是把值登记进容器。
# 按调用名判会把它算成「只登记」：于是真正在用的枚举常量、拒绝码被判成「从不产出」，
# 台账里凭空多出一批假缺口。容器类型才配叫登记，Optional 不配。
NON_REGISTRY_QUALIFIERS = {"Optional", "Objects", "Stream"}


def enclosing_opener(toks, i: int) -> int:
    """从 i 往前找包住它的那个开括号，返回下标；找不到返回 -1。"""
    depth = 0
    j = i - 1
    while j >= 0:
        tx = toks[j].text
        if tx in ")]}":
            depth += 1
        elif tx in "([{":
            if depth == 0:
                return j
            depth -= 1
        elif tx == ";":
            return -1
        j -= 1
    return -1


def is_registration(unit: Unit, tok_index: int) -> bool:
    """该出现点是否只是「登记」：数组初始化器里，或 List.of/Set.of/Map.of/add/put 一类容器调用的实参里。"""
    toks = unit.toks
    opener = enclosing_opener(toks, tok_index)
    if opener < 0:
        return False
    if toks[opener].text == "{":
        # 只有数组/集合初始化器才算登记；方法体、控制块的大括号不是
        prev = toks[opener - 1].text if opener >= 1 else ""
        return prev in ("=", ",", "(", "[", "]")
    if toks[opener].text != "(":
        return False
    callee = toks[opener - 1].text if opener >= 1 and toks[opener - 1].kind == "id" else ""
    if callee in REGISTRY_CALLEES:
        qualifier = ""
        if opener >= 3 and toks[opener - 2].text == "." and toks[opener - 3].kind == "id":
            qualifier = toks[opener - 3].text
        if qualifier in NON_REGISTRY_QUALIFIERS:
            return False
        return True
    # X.of(...) 这种：再看一层限定者
    if callee:
        return False
    return False


def is_direct_element(unit: Unit, tok_index: int) -> bool:
    """常量是容器实参本身（`Set.of(KIND)`、`facts.add(KIND)`），而不是被拿去算东西。

    `notes.add(CODE.code() + " " + …)` 里常量后面跟着 `.code()`：那是拿它拼字符串，是产出点。
    少了这条判断，最典型的产出点会被算成「登记」，真有产出点的码就被报成 HIGH（假缺口）。
    """
    toks = unit.toks
    nxt = toks[tok_index + 1].text if tok_index + 1 < len(toks) else ""
    return nxt in (",", ")", "}", "]")


def enum_usage(name: str, decl_rel: str, main_rels, test_rels, indexes, unit_by_rel):
    """枚举常量：(真正的产出点次数, 只被登记的次数, 只出现在注释里的次数, 测试里出现次数)。

    三种形态必须分开，只有第一种算产出（2026-11-30 主导者定）：

    ① javadoc / 行注释里的 `{@code X}` —— 注释不是判据，注释里写一万遍也不会有人抛这个码；
    ② 码表文件内部的自注册列表（`Code.X.code()` 摆在 `List.of(...)` 里）—— 登记不等于产出；
    ③ 码表文件之外的调用/抛出点（`NestedModules.java:248` 拼字符串那一处）—— 这才是产出。

    ② 的判法有两个条件，缺一个就漏：出现点在**声明文件之外**，且**不是**往容器里摆一个元素
    （`notes.add(CODE.code() + " …")` 里的常量后面还跟着 `.code()`，那是拿它算字符串，不是登记）。
    """
    used = registered = in_tests = 0
    for rel in main_rels:
        unit = unit_by_rel[rel]
        for (_line, _rk, _q, idx) in indexes[rel].positions.get(name, []):
            if is_registration(unit, idx) and (rel == decl_rel or is_direct_element(unit, idx)):
                registered += 1
            else:
                used += 1
    for rel in test_rels:
        in_tests += len(indexes[rel].positions.get(name, []))
    # 整词匹配：`POTION` 不能被 `POTION_ICONS` / `POTIONS` 算成「注释里提到过」，
    # 子串匹配会让一批白名单常量凭空多出「注释里的产出点」，把它们扣在债里。
    word = re.compile(r"(?<![A-Za-z0-9_$])" + re.escape(name) + r"(?![A-Za-z0-9_$])")
    commented = sum(1 for rel in main_rels if rel != decl_rel
                    for (_k, _l, text) in unit_by_rel[rel].comments if word.search(text))
    return used, registered, commented, in_tests


def count_refs(name: str, kind: str, rels, indexes, owner_simple: str = ""):
    """返回 (强引用, 弱引用, owner 限定引用)。

    owner 限定 = `OwnerName.name` 形态，是唯一能确定指向这个类型的证据；
    其余同名引用可能指向别的类型里的同名成员，所以单列出来。
    """
    strong_kinds = STRONG[kind]
    strong = weak = owner_qualified = 0
    for rel in rels:
        for (_line, rk, qualifier, _idx) in indexes[rel].positions.get(name, []):
            if rk in strong_kinds:
                strong += 1
                if qualifier and qualifier == owner_simple:
                    owner_qualified += 1
            else:
                weak += 1
    return strong, weak, owner_qualified


def field_read_write(name: str, rels, indexes, unit_by_rel):
    reads = writes = 0
    for rel in rels:
        unit = unit_by_rel[rel]
        for (line, _rk, _q, _idx) in indexes[rel].positions.get(name, []):
            if is_write_site(unit, line, name):
                writes += 1
            else:
                reads += 1
    return reads, writes


# ---------------------------------------------------------------------------
# 形态 1：已定义但无人消费
# ---------------------------------------------------------------------------

@dataclasses.dataclass
class Finding:
    hid: str
    shape: int
    category: str
    severity: str
    confidence: str
    file: str
    line: int
    member: str
    kind: str
    evidence: str = ""
    owner: str = ""
    why_hidden: str = ""
    uncertainty: str = ""
    snippet: list = dataclasses.field(default_factory=list)
    refs_main_outside: int = 0
    refs_same_file: int = 0
    refs_test: int = 0
    refs_weak_outside: int = 0
    refs_same_weak: int = 0
    refs_test_weak: int = 0
    refs_owner_qualified: int = 0
    name_shared_types: int = 1
    reads: int = 0
    writes: int = 0
    write_only: bool = False
    origin_category: str = ""   # 被 shim-api 覆盖前的类别（垫片里单列 placeholder-throw 要用）


def annotate_types(units: list[Unit]):
    decl_methods = collections.defaultdict(list)
    for u in units:
        for m in u.members:
            if m.kind == "method" and not m.component:
                decl_methods[m.owner].append(m)
    for u in units:
        for t in u.types:
            t.methods = decl_methods.get(t.fqn, [])


def build_hierarchy(units: list[Unit]):
    by_simple = collections.defaultdict(list)
    by_fqn = {}
    for u in units:
        for t in u.types:
            by_simple[t.name].append((t.fqn, t))
            by_fqn[t.fqn] = t
    return by_simple, by_fqn


def build_children(by_fqn, by_simple):
    children = collections.defaultdict(set)
    for fqn, t in by_fqn.items():
        for names in t.supers.values():
            for simple in names:
                for pfqn, _pt in by_simple.get(simple, []):
                    children[pfqn].add(fqn)
    return children


def overrides_of(fqn, name, arity, children, by_fqn, seen=None):
    """子类型里声明了同名同参方法的那些：模板默认值的证据。"""
    if seen is None:
        seen = set()
    out = []
    for child in sorted(children.get(fqn, ())):
        if child in seen:
            continue
        seen.add(child)
        ct = by_fqn.get(child)
        if ct is None:
            continue
        if any(x.name == name and x.arity == arity for x in ct.methods):
            out.append(child)
        out.extend(overrides_of(child, name, arity, children, by_fqn, seen))
    return out


def super_methods(decl: TypeDecl, by_simple, depth=0, seen=None):
    """该类型所有可解析父类型里声明的方法：name -> {arity}。"""
    if seen is None:
        seen = set()
    out = collections.defaultdict(set)
    if depth > 8:
        return out
    for names in decl.supers.values():
        for simple in names:
            for fqn, t in by_simple.get(simple, []):
                if fqn in seen:
                    continue
                seen.add(fqn)
                for m in t.methods:
                    out[m.name].add(m.arity)
                for k2, v2 in super_methods(t, by_simple, depth + 1, seen).items():
                    out[k2] |= v2
    return out


def string_literal_index(units: list[Unit]):
    """字面量内容 -> [(文件, 行)]。用于判断「码是否以字符串形式产出」。"""
    out = collections.defaultdict(list)
    for u in units:
        for t in u.toks:
            if t.kind == "str" and len(t.text) >= 2:
                body = t.text.strip('"')
                if body:
                    out[body].append((u.rel, t.line))
    return out


def shape1(units: list[Unit], indexes: dict):
    annotate_types(units)
    by_simple, _by_fqn = build_hierarchy(units)
    findings: list[Finding] = []
    skipped = collections.Counter()
    skipped_detail = collections.defaultdict(list)

    main_units = [u for u in units if not u.is_test]
    test_units = [u for u in units if u.is_test]
    unit_by_rel = {u.rel: u for u in units}
    main_rels = [u.rel for u in main_units]
    test_rels = [u.rel for u in test_units]
    strings = string_literal_index(units)
    owner_sets = collections.defaultdict(set)
    for u in units:
        for mem in u.members:
            owner_sets[(mem.kind, mem.name)].add(mem.owner)
    shared_names = {k: len(v) for k, v in owner_sets.items()}
    counter = 0

    for unit in main_units:
        for m in unit.members:
            if m.component:
                skipped["record 组件隐式访问器（javac 隐式生成，不参与判定）"] += 1
                continue
            if m.owner_kind == "annotation":
                skipped["注解类型元素（由编译器隐式消费）"] += 1
                continue
            if m.kind == "method":
                if m.name == "main":
                    skipped["程序入口 main"] += 1
                    continue
                if "@Override" in m.annotations:
                    skipped["带 @Override 的实现"] += 1
                    continue
            vis = visibility(m)
            # 形态 1 的 registered-only 讲的是「码登记进表、全仓没有任何产出点」，
            # 与成员对外可不可见无关：包私有/private 的码表同样是我们自己的码表，一样要判。
            # internal-only 的判据才带可见性（「可见性过宽或外部接线缺失」），它仍受下面的门槛约束。
            if m.kind == "enum_const":
                enum_used, enum_registered, enum_commented, enum_in_tests = enum_usage(
                    m.name, unit.rel, main_rels, test_rels, indexes, unit_by_rel)
                # 测试里用过、产品里没有产出点：那是 test-only 的账，交给通用分支判，
                # 不许在这里混成「只在表里登记」——两栏的处置不一样。
                if (enum_used == 0 and enum_in_tests == 0
                        and (enum_registered > 0 or enum_commented > 0)):
                    literal_sites = [site for site in strings.get(m.name, [])
                                     if site[0] != unit.rel and not site[0].startswith("src/test/")]
                    where = []
                    if enum_registered:
                        where.append(f"登记 {enum_registered} 次（码表自注册列表/容器）")
                    if enum_commented:
                        where.append(f"注释 {enum_commented} 处（javadoc 的 {{@code}} 不算产出）")
                    if enum_in_tests:
                        where.append(f"测试 {enum_in_tests} 处")
                    where_text = "、".join(where) or "无"
                    counter += 1
                    if literal_sites:
                        first = literal_sites[0]
                        findings.append(Finding(
                            hid=f"HE1-{counter:04d}", shape=1, category="registered-only", severity="MED",
                            confidence="HIGH", file=unit.rel, line=m.line,
                            member=f"{m.owner.split('.')[-1]}#{m.name}", kind="enum_const", owner=m.owner,
                            evidence=(f"枚举常量只被登记 {enum_registered} 次；"
                                      f"同名字符串在 {first[0]}:{first[1]} 出现"),
                            why_hidden=("这个码以字符串字面量的形式在别处产出，枚举常量本身无人使用："
                                        "同一个码有两处来源（枚举 + 字符串），改名只改一处就会漂移。"),
                            uncertainty="字符串与枚举可能是有意的分工（枚举只做校验），需看产出点。",
                            snippet=snippet(unit, m.line, 3)))
                    else:
                        findings.append(Finding(
                            hid=f"HE1-{counter:04d}", shape=1, category="registered-only", severity="HIGH",
                            confidence="HIGH", file=unit.rel, line=m.line,
                            member=f"{m.owner.split('.')[-1]}#{m.name}", kind="enum_const", owner=m.owner,
                            evidence=(f"src/main 以内没有任何产出点，只有：{where_text}；全仓无同名字符串。"
                                      "三种形态里只有「码表文件之外的调用/抛出点」算产出"),
                            why_hidden=("这个码只被登记进一张表（或只在注释里被提到），没有任何 throw / "
                                        "switch / 判断真的用到它，也没有字符串形式的产出点："
                                        "码存在、表里有，但没人会抛出它。"),
                            uncertainty="若通过反射按名字查表并抛出，本工具看不到。",
                            snippet=snippet(unit, m.line, 3)))
                    continue
            vis = visibility(m)
            if vis not in ("public", "protected"):
                skipped[f"{vis or '包私有'}成员（形态 1 只看 public/protected）"] += 1
                continue

            owner_decl = next((t for t in unit.types if t.fqn == m.owner), None)
            if owner_decl is not None and m.kind == "method":
                if m.arity in super_methods(owner_decl, by_simple, ).get(m.name, set()):
                    skipped["父类型/接口声明的同名同参方法（可能经动态派发消费）"] += 1
                    skipped_detail["override"].append(f"{unit.rel}:{m.line} {m.owner}#{m.name}")
                    continue

            owner_simple = m.owner.split(".")[-1]
            outside_rels = [r for r in main_rels if r != unit.rel]
            s_out, w_out, q_out = count_refs(m.name, m.kind, outside_rels, indexes, owner_simple)
            s_same, w_same, _q_same = count_refs(m.name, m.kind, [unit.rel], indexes, owner_simple)
            s_test, w_test, _q_test = count_refs(m.name, m.kind, test_rels, indexes, owner_simple)
            same_use = s_same + w_same
            test_use = s_test + w_test
            reads = writes = 0
            if m.kind == "field":
                reads, writes = field_read_write(m.name, main_rels + test_rels, indexes, unit_by_rel)

            write_only = m.kind == "field" and writes > 0 and reads == 0
            if s_out > 0 and not write_only:
                continue

            if write_only:
                category, severity, confidence = "write-only-field", "HIGH", "MED"
                why = ("字段有赋值、从未被读取：数据被承载但没有任何判断或输出消费它，"
                       "台账里有值而报表恒为默认值。")
                uncertainty = "若通过反射/序列化按字段名读写（本工具看不到），会误判为只写。"
            elif same_use > 0:
                category, severity, confidence = "internal-only", "MED", "HIGH"
                why = ("public/protected 成员只被声明文件自己引用，声明文件之外 0 引用："
                       "可见性过宽，或外部接线缺失。")
                uncertainty = ""
            elif test_use > 0:
                category, severity, confidence = "test-only", "HIGH", ("MED" if s_test > 0 else "LOW")
                why = ("产品路径 0 引用、只有 src/test 引用：测试绿是因为测试自己调它，"
                       "产品链路从未接线。")
                uncertainty = ("测试可能通过宿主/反射间接驱动它，需人工确认调用链。"
                               if s_test > 0 else "测试里只有裸名出现，可能是同名局部变量。")
            elif w_out > 0:
                category, severity, confidence = "weak-ref-only", "LOW", "LOW"
                why = (f"声明文件之外只有 {w_out} 处弱形态出现（裸标识符，不是 x.name / name() / "
                       "case name），可能是同名局部变量，不足以证明被消费。")
                uncertainty = "需人工打开这些位置确认是否真是该成员。"
            elif m.kind == "enum_const" and _enumerates_own_values(unit):
                category, severity, confidence = "enum-table", "LOW", "HIGH"
                why = ("枚举常量本身 0 次按名引用，但声明它的枚举在文件内用 values() 建了查找表："
                       "常量由表按 key/实例寻址，按名引用数不是它的消费方式。"
                       "白名单/规则表属此形态，与「定义了没有任何消费方」不是一回事。")
                uncertainty = ("若这张表本身也没人查，问题在查表那一侧（已由该表的消费方单独判），"
                               "不在这些常量上。")
            else:
                category = "unconsumed"
                severity = "HIGH" if (m.kind == "enum_const" or is_guard(m)) else "MED"
                confidence = "HIGH"
                why = ("声明了 public/protected 成员，但全仓（含声明文件自身）0 引用："
                       "数据承载/判据/契约写了，消费方从未接线。")
                uncertainty = ""

            shared = shared_names.get((m.kind, m.name), 1)
            if shared > 1 and category in ("internal-only", "test-only", "write-only-field"):
                extra = (f"同名成员分布在 {shared} 个类型上，引用计数按同名统计、可能交叉；"
                         f"其中 owner 限定引用 {q_out} 条。")
                uncertainty = (uncertainty + " " + extra).strip()

            if m.kind == "method" and owner_decl is not None and category in ("unconsumed", "test-only"):
                ext = sorted({x for k in ("extends", "implements") for x in owner_decl.supers.get(k, [])
                              if x not in by_simple})
                if ext:
                    # 索引外的父类型解析不到成员，无法排除本方法就是它的实现（由库/框架动态派发消费）。
                    confidence = "LOW"
                    severity = "LOW"
                    uncertainty = (f"所属类型继承了索引外类型 {','.join(ext[:3])}，"
                                   "无法排除该方法由父类型按接口派发调用；同一项目里 "
                                   "ASM 访问器、javax.tools.FileObject 这类实现都属此形。")

            origin_category = ""
            if is_shim(unit.rel) and category != "write-only-field":
                origin_category = category
                category, severity, confidence = "shim-api", "LOW", "HIGH"
                why = ("上游包名下的兼容垫片：这些成员是给模组字节码按上游语义调用的，"
                       "我们自己的代码不调用属正常。单列一栏，看得见而不是剔除。")
                uncertainty = "垫片类里若有只有我们才会用的方法，也会落在这里，需人工区分。"

            counter += 1
            findings.append(Finding(
                hid=f"HE1-{counter:04d}", shape=1, category=category, severity=severity,
                confidence=confidence, file=unit.rel, line=m.line,
                member=f"{m.owner.split('.')[-1]}#{m.name}", kind=m.kind, owner=m.owner,
                refs_main_outside=s_out, refs_same_file=s_same, refs_test=s_test,
                refs_weak_outside=w_out, refs_same_weak=w_same, refs_test_weak=w_test,
                refs_owner_qualified=q_out, name_shared_types=shared_names.get((m.kind, m.name), 1),
                reads=reads, writes=writes, write_only=write_only,
                origin_category=origin_category,
                why_hidden=why, uncertainty=uncertainty, snippet=snippet(unit, m.line, 3)))

    # ---- 整类未被调用：类名在声明文件之外 0 引用，且没有任何 public 成员被外部引用 ----
    for unit in main_units:
        for t in unit.types:
            # 只看顶层类：嵌套类在同文件内被用是正常形态
            top_level_fqn = f"{unit.package}.{t.name}" if unit.package else t.name
            if t.fqn != top_level_fqn:
                skipped["嵌套类（文件内部使用不算未调用）"] += 1
                continue
            entry_methods = [m for m in unit.members
                             if m.owner == t.fqn and m.kind == "method" and m.name == "main"]
            if entry_methods:
                skipped["程序入口类（有 main，不算未被调用）"] += 1
                continue
            own_rels = [r for r in main_rels if r != unit.rel]
            outside_name, _, _ = count_refs(t.name, "type", own_rels, indexes, t.name)
            same_name, _, _ = count_refs(t.name, "type", [unit.rel], indexes, t.name)
            test_name, _, _ = count_refs(t.name, "type", test_rels, indexes, t.name)
            inside_members = sum(1 for m in unit.members if m.owner == t.fqn and not m.component)
            if outside_name > 0:
                continue
            by_name = [site for site in strings.get(t.name, []) + strings.get(t.fqn, [])
                       if site[0] != unit.rel and not site[0].startswith("src/test/")]
            if by_name:
                counter += 1
                first = by_name[0]
                findings.append(Finding(
                    hid=f"HE1-{counter:04d}", shape=1, category="class-by-name",
                    severity="LOW", confidence="HIGH", file=unit.rel, line=t.line,
                    member=t.fqn.split(".")[-1], kind="class", owner=t.fqn,
                    evidence=(f"类名文件外类型引用 0，但类名以字符串字面量出现在 "
                              f"{first[0]}:{first[1]}（共 {len(by_name)} 处）"),
                    why_hidden=("按字符串类名装载（Class.forName / ServiceLoader / 资源清单）的类，"
                                "调用点在图里不存在，按引用数判死是假缺陷。"),
                    uncertainty="字符串可能与真正的装载无关（日志文案、映射键），需看那一行的上下文。",
                    snippet=snippet(unit, t.line, 3)))
                continue
            if inside_members == 0:
                skipped["没有成员的类（纯标记/空类）"] += 1
                continue
            counter += 1
            severity = "HIGH"
            confidence = "HIGH"
            category = "class-unused"
            if is_shim(unit.rel):
                category, severity = "shim-api", "LOW"
            if test_name > 0:
                category, confidence = "class-test-only", "MED"
                why = ("整类只在 src/test 出现、src/main 里 0 引用：能力有测试、产品链路没接，"
                       "等于「修好了但根本没生效」。")
                uncertainty = "测试可能通过反射/服务发现装载它，需确认调用链。"
            else:
                why = ("整类的名字在 src/main 里除自身文件外 0 引用：没有任何 new、类型引用、"
                       "或静态调用指向它。单成员未消费只是「少接线」，整类未调用是「这块能力没上线」。")
                uncertainty = "若通过反射/ServiceLoader/字符串类名装载，本工具看不到。"
            findings.append(Finding(
                hid=f"HE1-{counter:04d}", shape=1, category=category, severity=severity,
                confidence=confidence, file=unit.rel, line=t.line,
                member=t.fqn.split(".")[-1], kind="class", owner=t.fqn,
                evidence=f"类名文件外引用 0（本文件内 {same_name} 次，测试 {test_name} 次）",
                why_hidden=why, uncertainty=uncertainty, snippet=snippet(unit, t.line, 3)))

    return findings, skipped, skipped_detail


def is_guard(m: Member) -> bool:
    return m.kind == "method" and m.name.lower().startswith(GUARD_PREFIXES)


def visibility(m: Member) -> str:
    for v in ("public", "protected", "private"):
        if v in m.modifiers:
            return v
    return ""


def snippet(unit: Unit, line: int, width: int) -> list:
    lo = max(0, line - 2)
    hi = min(len(unit.lines), line + width - 1)
    return [f"{n+1}: {unit.lines[n]}" for n in range(lo, hi)]


# ---------------------------------------------------------------------------
# 形态 2：桩与占位
# ---------------------------------------------------------------------------

# 「上下文暗示应有真实数据」的名字：这类方法存在的理由是回答问题，返回常量即桩。
DATA_NAME_PREFIXES = (
    "get", "is", "has", "can", "should", "find", "load", "read", "parse", "resolve", "compute",
    "count", "list", "scan", "lookup", "describe", "report", "snapshot", "summary", "total",
    "build", "convert", "collect", "entries", "records", "values", "options", "flags", "codes",
    "declarations", "open", "all", "of", "support", "detect",
)

# 上游兼容垫片：按 AGENTS.md，垫片里没实现的成员宁可抛 UnsupportedOperationException，不算占位。
SHIM_PREFIXES = (
    "src/main/java/net/fabricmc/",
    "src/main/java/net/minecraftforge/",
    "src/main/java/net/neoforged/",
    "src/main/java/org/spongepowered/",
    "src/main/java/org/apache/",
    "src/main/java/com/mojang/",
    "src/main/java/cpw/mods/",
)

# 前缀表版本：口径变了这个数就加一，报告里写出来。
# 不写它，同一个「工具缺口」会一轮一轮被当成新回归——每轮都要人肉扣一遍。
SHIM_PREFIX_VERSION = 3

EMPTYISH_NAME = re.compile(r"(?i)(empty|none|nil|blank|noop|zero)")

TODO_MARKERS = ("TODO", "FIXME", "XXX", "TBD", "未实现", "待实现", "尚未实现", "暂未", "先这样", "还没实现")

# 拒绝句里的「未实现/占位」是正确行为，不是占位异常
TODO_NEGATIONS = ("禁止", "不许", "不得", "不要", "绝不", "不做", "严禁")

EMPTY_FACTORY_SEQUENCES = {
    ("Map", ".", "of", "(", ")"): "Map.of()",
    ("List", ".", "of", "(", ")"): "List.of()",
    ("Set", ".", "of", "(", ")"): "Set.of()",
    ("Map", ".", "ofEntries", "(", ")"): "Map.ofEntries()",
    ("Collections", ".", "emptyMap", "(", ")"): "Collections.emptyMap()",
    ("Collections", ".", "emptyList", "(", ")"): "Collections.emptyList()",
    ("Collections", ".", "emptySet", "(", ")"): "Collections.emptySet()",
    ("new", "HashMap", "<", ">", "(", ")"): "new HashMap<>()",
    ("new", "LinkedHashMap", "<", ">", "(", ")"): "new LinkedHashMap<>()",
    ("new", "ArrayList", "<", ">", "(", ")"): "new ArrayList<>()",
    ("new", "HashSet", "<", ">", "(", ")"): "new HashSet<>()",
}

DEFAULT_LITERALS = {
    "null": "null", "0": "0", "0L": "0L", "false": "false", "\"\"": '""', "''": "''",
}


def looks_like_data(name: str) -> bool:
    return name.lower().startswith(DATA_NAME_PREFIXES)


def _enumerates_own_values(unit) -> bool:
    """声明文件自己用 values() 建过表（枚举即查找表）：常量按 key/实例消费，不该按名引用判死。"""
    return any("values()" in line for line in unit.lines)


def is_shim(rel: str) -> bool:
    return rel.startswith(SHIM_PREFIXES)


def empty_factory(toks, a: int, b: int):
    """若 [a,b) 恰好是一个空集合工厂调用，返回它的写法。"""
    if a < 0 or b <= a:
        return None
    return EMPTY_FACTORY_SEQUENCES.get(tuple(t.text for t in toks[a:b]))


def top_level_returns(unit: Unit, m: Member):
    """方法体里 brace 深度 0 的 return 语句：[(行, 表达式起点, 分号下标, 是否唯一语句)]。"""
    toks = unit.toks
    out = []
    depth = 0
    i = m.body_start + 1
    while i < m.body_end:
        tx = toks[i].text
        if tx in "([{":
            depth += 1
        elif tx in ")]}":
            depth -= 1
        elif depth == 0 and tx == "return":
            semi = stmt_end(toks, i, m.body_end)
            sole = (i == m.body_start + 1 and semi == m.body_end - 1)
            out.append((toks[i].line, i + 1, semi, sole))
            i = semi
        i += 1
    return out


def has_abstain(m: Member, owner_decl) -> bool:
    if "ExplicitAbstain" in (m.annotations or ()):
        return True
    return owner_decl is not None and "ExplicitAbstain" in (owner_decl.annotations or ())


ANNOTATION_CONTAINERS = ("AnnotationElements", "AnnotationValue", "AnnotationTree", "ElementValues")


def detect_annotation_constant(unit: Unit, m: Member):
    """收了注解元素容器却从不读它、只返回常量：注解上写什么都影响不了结果。"""
    holders = [p for p in (m.params or ()) if any(c in p[0] for c in ANNOTATION_CONTAINERS)]
    if not holders:
        return None
    param_names = {p[1] for p in (m.params or ()) if p[1] and p[1] != "this"}
    toks = unit.toks
    for i in range(m.body_start + 1, m.body_end):
        if toks[i].kind == "id" and toks[i].text in param_names:
            return None
    rets = top_level_returns(unit, m)
    if len(rets) != 1:
        return None
    line, a, b, sole = rets[0]
    if not sole or b <= a:
        return None
    expr = toks[a:b]
    if any(t.text == "(" for t in expr):
        return None
    simple = (len(expr) == 1 and (expr[0].kind in ("num", "str", "chr")
                                  or expr[0].text in ("null", "true", "false")))
    member_select = all(t.kind in ("id", "kw") or t.text == "." for t in expr)
    if not (simple or member_select):
        return None
    return line, "".join(t.text for t in expr)


def shape2(units: list[Unit], children=None, by_fqn=None):
    findings: list[Finding] = []
    skipped = collections.Counter()
    unit_by_rel = {u.rel: u for u in units}
    counter = 0

    for unit in [u for u in units if not u.is_test]:
        owners = {t.fqn: t for t in unit.types}
        toks = unit.toks
        for m in unit.members:
            owner_decl = owners.get(m.owner)
            if m.component:
                continue
            if has_abstain(m, owner_decl):
                skipped["带 @ExplicitAbstain 的方法/类（显式弃权，不判）"] += 1
                continue

            if m.kind == "method" and m.body_start >= 0:
                if "@Override" in (m.annotations or ()):
                    skipped["带 @Override 的方法（父约定决定返回值，如 ASM 访问器返回 null）"] += 1
                else:
                    overrides = (overrides_of(m.owner, m.name, m.arity, children, by_fqn)
                                 if children is not None and by_fqn is not None else [])
                    ann_const = detect_annotation_constant(unit, m)
                    if ann_const is not None:
                        counter += 1
                        findings.append(Finding(
                            hid=f"HE2-{counter:04d}", shape=2, category="annotation-constant",
                            severity="HIGH", confidence="HIGH", file=unit.rel, line=ann_const[0],
                            member=f"{m.owner.split('.')[-1]}#{m.name}", kind="method", owner=m.owner,
                            evidence=f"return {ann_const[1]};",
                            why_hidden=("方法收了注解元素容器却从不读它，直接返回常量："
                                        "注解上写什么都影响不了结果，下游按它分支的地方等于固定值。")
                            if not overrides else (
                                "方法收了注解元素容器却不读它、返回常量（模板默认值形态）。"),
                            uncertainty=("" if not overrides else
                                         f"有 {len(overrides)} 个同名覆写读取了注解元素"
                                         f"（{', '.join(x.split('.')[-1] for x in overrides[:3])}），"
                                         "恒值大概率是该形态的模板默认值，不是桩。"),
                            snippet=snippet(unit, ann_const[0], 3)))
                        if overrides:
                            findings[-1].category = "template-default"
                            findings[-1].severity = "LOW"
                    # --- 无条件返回默认值 / 空集合 ---
                    for (line, expr_a, expr_b, sole) in top_level_returns(unit, m):
                        expr = [t.text for t in toks[expr_a:expr_b]]
                        factory = empty_factory(toks, expr_a, expr_b)
                        literal = DEFAULT_LITERALS.get("".join(expr)) if len(expr) == 1 else None

                        if m.returns_void:
                            continue
                        if factory is None and literal is None:
                            continue
                        if ann_const is not None:
                            continue
                        if factory is None and m.returns_optional:
                            skipped["Optional 返回值（null 在这里不是合法写法，不判）"] += 1
                            continue

                        data = looks_like_data(m.name)
                        if factory and not sole:
                            # 循环里逐个筛选、末尾返回空集合是「没找到」的正常写法，不判
                            skipped["方法末尾返回空集合（找不到即空，属正常写法）"] += 1
                            continue
                        if factory:
                            category, severity = "stub-empty-collection", "HIGH"
                            evidence = f"return {factory};"
                            why = ("方法承诺给出集合，但只有这一条返回空集合：调用方拿到的永远是空，"
                                   "「查了没有」与「没接上」在调用方眼里无法区分。")
                        elif sole and data:
                            category, severity = "stub-return", "HIGH"
                            evidence = f"return {''.join(expr)};"
                            why = ("方法名承诺回答问题（get/find/resolve/count…），方法体只有一条默认值返回："
                                   "调用方永远拿到 '没有/零/否'，判据等于不存在。")
                        elif sole:
                            category, severity = "stub-return", "MED"
                            evidence = f"return {''.join(expr)};"
                            why = "方法体只有一条默认值返回，先确认这是不是一个还没实现的桩。"
                        else:
                            category, severity = "stub-return", ("MED" if data else "LOW")
                            evidence = f"… return {''.join(expr)};"
                            why = ("走到方法末尾时无条件给默认值：前面的分支没覆盖到的情形被默认值顶替，"
                                   "失败原因被丢掉。")

                        if literal in ("0", "false", "null") and m.name.lower().startswith(("is", "has", "can")):
                            uncertainty = "谓词返回假值也可能是真实语义（能力确实不支持），需读实现确认。"
                        elif literal == "null":
                            uncertainty = "返回 null 若被调用方当「没有」处理，属正常；关键在于调用方是否会忽略它。"
                        else:
                            uncertainty = ""
                        if overrides:
                            category, severity = "template-default", "LOW"
                            uncertainty = (f"有 {len(overrides)} 个同名覆写"
                                           f"（{', '.join(x.split('.')[-1] for x in overrides[:3])}），"
                                           "恒值大概率是模板默认值，不是桩。")
                        counter += 1
                        findings.append(Finding(
                            hid=f"HE2-{counter:04d}", shape=2, category=category, severity=severity,
                            confidence="HIGH" if sole else "MED", file=unit.rel, line=line,
                            member=f"{m.owner.split('.')[-1]}#{m.name}", kind="method",
                            owner=m.owner, evidence=evidence, why_hidden=why,
                            uncertainty=uncertainty, snippet=snippet(unit, line, 3)))

                    # --- 占位异常 ---
                    for i in range(m.body_start + 1, m.body_end - 1):
                        if toks[i].text != "throw" or toks[i + 1].text != "new":
                            continue
                        type_tok = toks[i + 2].text if toks[i + 2].kind == "id" else ""
                        if type_tok not in ("UnsupportedOperationException", "AssertionError",
                                            "IllegalStateException", "IllegalArgumentException"):
                            continue
                        semi = stmt_end(toks, i, m.body_end)
                        message = " ".join(t.text for t in toks[i:semi] if t.kind == "str")
                        todo = any(mark in message for mark in TODO_MARKERS) and not any(
                            neg in message for neg in TODO_NEGATIONS)
                        origin_category = ""
                        if is_shim(unit.rel):
                            # 垫片里抛「未实现」是守法形态（失败要响，不许返回假值），不进 HIGH；
                            # 但它必须能数出来——它们就是「本次放弃的能力」，启动摘要要逐条列。
                            category, severity, conf = "shim-api", "LOW", "HIGH"
                            origin_category = "placeholder-throw"
                            skipped["垫片里的未实现成员（单列为 shim-api，不进 HIGH）"] += 1
                        elif type_tok == "UnsupportedOperationException":
                            if todo:
                                category, severity, conf = "placeholder-throw", "HIGH", "HIGH"
                            else:
                                category, severity, conf = "unsupported-throw", "MED", "MED"
                        elif todo:
                            category, severity, conf = "placeholder-throw", "HIGH", "HIGH"
                        else:
                            continue
                        if overrides:
                            category, severity = "template-default", "LOW"
                            uncertainty = (f"有 {len(overrides)} 个同名覆写"
                                           f"（{', '.join(x.split('.')[-1] for x in overrides[:3])}），"
                                           "恒值大概率是模板默认值，不是桩。")
                        counter += 1
                        findings.append(Finding(
                            hid=f"HE2-{counter:04d}", shape=2, category=category, severity=severity,
                            confidence=conf, file=unit.rel, line=toks[i].line,
                            member=f"{m.owner.split('.')[-1]}#{m.name}", kind="method",
                            owner=m.owner, evidence=f"throw new {type_tok}({message.strip()[:60]})",
                            why_hidden=("这条路径一旦被走到就抛异常——能力没做却留了一个可到达的入口，"
                                        "而且拒绝理由是一句 TODO。" if todo else
                                        "方法声明了能力，实现却是「不支持」：调用方无法从签名看出来。"),
                            uncertainty="若该成员只被明确的错误路径调用，属正常；需看调用点。" if not todo else "",
                            origin_category=origin_category,
                            snippet=snippet(unit, toks[i].line, 3)))

            if m.kind == "field" and m.init_start >= 0 and visibility(m) in ("public", "protected"):
                factory = empty_factory(toks, m.init_start, m.init_end)
                if not factory:
                    continue
                if EMPTYISH_NAME.search(m.name):
                    skipped["名字含 empty/none 的空集合常量（本意就是空）"] += 1
                    continue
                counter += 1
                findings.append(Finding(
                    hid=f"HE2-{counter:04d}", shape=2, category="empty-collection-field",
                    severity="MED", confidence="MED", file=unit.rel, line=m.line,
                    member=f"{m.owner.split('.')[-1]}#{m.name}", kind="field", owner=m.owner,
                    evidence=f"{m.name} = {factory}",
                    why_hidden=("承载字段初始化成空集合：只要没有别处往里写，它上报出来的永远是 0 条 / 空表，"
                                "而报表照样是绿的（台账恒为 0 的典型成因）。"),
                    uncertainty="若构造期或别处会填入内容，属正常；需看写入点。",
                    snippet=snippet(unit, m.line, 3)))

    return findings, skipped, {}


# ---------------------------------------------------------------------------
# 形态 4：测试假绿
# ---------------------------------------------------------------------------

TEST_ANNOTATIONS = ("@Test", "@ParameterizedTest", "@RepeatedTest", "@TestFactory", "@TestTemplate")

SKIP_ANNOTATIONS = ("@Disabled", "@Ignore")

ASSUME_CALLS = {"assumeTrue", "assumeFalse", "assumeThat", "abort"}

NULL_ONLY_CALLS = {"assertNotNull", "assertNull"}

SOURCE_ANNOTATIONS = ("@ValueSource", "@CsvSource", "@EnumSource", "@MethodSource", "@ArgumentSource")


def annotation_raw(m) -> str:
    return " ".join(m.anno_raw or ())


def is_test_method(m) -> bool:
    return any(a.startswith(TEST_ANNOTATIONS) for a in (m.anno_raw or ()))


def is_skipped_test(m) -> bool:
    return any(a.startswith(SKIP_ANNOTATIONS) for a in (m.anno_raw or ()))


def call_sites(unit: Unit, m: Member):
    """方法体里的调用点：[(被调名, 左括号下标, 行)]。"""
    toks = unit.toks
    out = []
    for i in range(m.body_start + 1, m.body_end - 1):
        if toks[i].kind == "id" and toks[i + 1].text == "(":
            out.append((toks[i].text, i + 1, toks[i].line))
    return out


def args_text(toks, open_idx: int) -> str:
    close = stmt_end(toks, open_idx, len(toks))
    return "".join(t.text for t in toks[open_idx:close])


def _tok_text(toks, start, end):
    return "".join(x.text for x in toks[start:end])


TEXT_SOURCE_MARKERS = (
    "Files.readAllLines", "Files.readString", "Files.lines", "readLine(",
    "getResourceAsStream", "readAllBytes", ".lines(",
)


def _field_narrow_pattern(toks, body_text):
    """正则通常提成字段（`private static final Pattern ROW = Pattern.compile("...")`），
    方法体里只剩 `ROW.matcher(...)`。只搜方法体会漏掉这种写法——IrSpecDocTest 正是这样。"""
    for i in range(2, len(toks) - 1):
        if toks[i].text != 'compile' or toks[i + 1].text != '(' or toks[i + 2].kind != 'str':
            continue
        found = _literal_alternation(toks[i + 2].text)
        if not found:
            continue
        name = ''
        for j in range(i - 1, max(0, i - 9), -1):
            if toks[j].text == '=':
                if toks[j - 1].kind == 'id':
                    name = toks[j - 1].text
                break
        if name and name in body_text:
            return found
    return None


def _matches_without_else(toks, start, end):
    """`if (m.matches())` 只在命中时做事、没有 else —— 认不出的行同样被静默丢掉。

    返回该 if 的行号；没有这种形态时返回 0。这是 IrSpecDocTest 的真身：它没有 `continue`，
    只是把「匹配上的行」放进 map，匹配不上的既不进结果也不报错。
    """
    depth = 0
    saw_else = False
    for i in range(start, end):
        if toks[i].text == 'if' and i + 1 < end and toks[i + 1].text == '(':
            j = i + 2
            hit = False
            parens = 1
            while j < end:
                if toks[j].text == '(':
                    parens += 1
                elif toks[j].text == ')':
                    parens -= 1
                    if parens == 0:
                        break
                elif toks[j].text in ('matches', 'find'):
                    hit = True
                j += 1
            if not hit:
                continue
            k = j + 1
            if k < end and toks[k].text == '{':
                depth = 1
                k += 1
                while k < end and depth > 0:
                    if toks[k].text == '{':
                        depth += 1
                    elif toks[k].text == '}':
                        depth -= 1
                    k += 1
            saw_else = k < end and toks[k].text == 'else'
            if not saw_else:
                return toks[i].line
    return 0


def _literal_alternation(raw):
    """从正则原文里取出「字面量候选组」：`(必填|可选)` → `必填|可选`。

    这是「判据从没生效」的真身：正则只认「必填|可选」，文档里写的是「选填」，于是那一行
    从来没被读过。整条正则不必是纯候选集合——IrSpecDocTest 那条前面还有一堆 `\|\s*`，
    但决定「接受哪些词」的仍是这个括号组。
    """
    if '|' not in raw:
        return None
    for m in re.finditer(r'\(([^()|]+(?:\|[^()|]+)+)\)', raw):
        alternatives = m.group(1).split('|')
        if not (2 <= len(alternatives) <= 12):
            continue
        if all(a and all(ch.isalnum() or ch in '_ -' or ord(ch) > 127 for ch in a) for a in alternatives):
            return m.group(1)
    return None


def _narrow_token_pattern(toks, start, end):
    """方法体里 `Pattern.compile("...")` 内出现的字面量候选组。"""
    for i in range(start, end):
        if toks[i].kind != 'str':
            continue
        found = _literal_alternation(toks[i].text)
        if found:
            return found
    return None


def shape8(units: list[Unit]):
    """读文本/读表格然后比对的地方，判据的输入形态对不上就静默跳过（IrSpecDocTest 就是这个）。"""
    findings: list[Finding] = []
    skipped = collections.Counter()
    counter = 0

    for unit in units:
        toks = unit.toks
        for m in unit.members:
            if m.kind != 'method' or m.body_start < 0 or m.body_end <= m.body_start:
                continue
            body = _tok_text(toks, m.body_start, m.body_end)
            if not any(marker in body for marker in TEXT_SOURCE_MARKERS):
                continue
            has_skip = False
            skip_line = 0
            for i in range(m.body_start, m.body_end):
                if toks[i].kind == 'kw' and toks[i].text == 'continue':
                    has_skip = True
                    skip_line = toks[i].line
                    break
            if not has_skip:
                else_line = _matches_without_else(toks, m.body_start, m.body_end)
                if else_line:
                    has_skip = True
                    skip_line = else_line
            if not has_skip:
                for i in range(m.body_start, m.body_end - 3):
                    if (toks[i].text == 'return' and toks[i + 1].text == 'Optional'
                            and toks[i + 2].text == '.' and toks[i + 3].text == 'empty'):
                        has_skip = True
                        skip_line = toks[i].line
                        break
            if not has_skip:
                continue
            if any(word in body for word in ('throw', 'refuse', 'HostFailure', 'Refusals.', 'requireNonNull')):
                stats_note = '有失败路径'
                skipped['读文本 + 跳过，但同方法里有 throw/拒绝路径（不报）'] += 1
                del stats_note
                continue
            pattern = _narrow_token_pattern(toks, m.body_start, m.body_end)
            if pattern is None:
                pattern = _field_narrow_pattern(toks, body)
            # 「跳过」有两种：跳过空行/注释/非目标行（正当），跳过认不出的条目（判据从没生效）。
            # 有没有写死的接受集，是区分这两种的最强信号；拿不到接受集时才看跳过条件的形状。
            guard = "|".join(unit.lines[max(0, skip_line - 5):skip_line])
            benign = pattern is None and any(marker in guard for marker in
                                             ("isBlank", "isEmpty", ".trim()", "length() == 0",
                                              "startsWith(", "contains(", "matches(\"#"))
            counter += 1
            why = (f"方法 {m.owner}#{m.name} 从文本源读入后，对**认不出的行**直接 `continue` 跳过，"
                   "而同方法里没有任何 throw/拒绝路径：输入形态与判据对不上时，那一行既不进结果也不报错。"
                   "这类地方最贵的后果是「判据从没生效过」——两边永远相等，因为对不上的那部分从没参与比较")
            if pattern:
                why += f"；接受集是写死的字面量集合 `{pattern}`"
            findings.append(Finding(
                hid='', shape=8, category='silent-skip',
                severity='MED' if (unit.is_test or benign) else 'HIGH',
                confidence='LOW' if benign else ('HIGH' if pattern else 'MED'),
                file=unit.rel, line=skip_line,
                member=m.owner + '#' + m.name, kind='method',
                evidence=(f"接受集 `{pattern}`" if pattern else '无字面量集合（按「读文本 + continue + 无失败路径」报）'),
                owner=m.owner,
                why_hidden=why,
                uncertainty=("跳过条件里出现了空行/注释/无关键判断，多半是正当跳过" if benign
                             else ('' if pattern else '没有写死的接受集，也可能是「跳过注释/空行」这类正当跳过，需人工确认')),
                snippet=unit.lines[max(0, min(m.line - 1, skip_line - 6)):skip_line + 1],
            ))
    return findings, skipped


def shape4(units: list[Unit]):
    findings: list[Finding] = []
    skipped = collections.Counter()
    counter = 0
    stats = collections.Counter()

    for unit in [u for u in units if u.is_test]:
        for m in unit.members:
            if m.kind != "method" or m.body_start < 0:
                continue
            if is_skipped_test(m):
                stats["skipped_tests"] += 1
                skipped["@Disabled / @Ignore 的方法（已单独报出，不再判断言）"] += 1
                counter += 1
                reason = next((a for a in m.anno_raw if a.startswith(SKIP_ANNOTATIONS)), "@Disabled")
                findings.append(Finding(
                    hid=f"HE4-{counter:04d}", shape=4, category="disabled-test", severity="MED",
                    confidence="HIGH", file=unit.rel, line=m.line,
                    member=f"{m.owner.split('.')[-1]}#{m.name}", kind="method", owner=m.owner,
                    evidence=reason[:70],
                    why_hidden=("被禁用的用例在人眼里是「有一个覆盖」，在闸门眼里是 0："
                                "它不会失败、不会告警，只会在报告里占一行绿。"),
                    uncertainty="临时禁用的排查用例属正常，需确认是否有恢复计划。",
                    snippet=snippet(unit, m.line, 3)))
                continue

            if not is_test_method(m):
                continue

            stats["tests"] += 1
            raw = annotation_raw(m)
            body_calls = call_sites(unit, m)
            names = {name for (name, _p, _l) in body_calls}
            assertions = {n for n in names if "assert" in n.lower()}
            expects = {"expectThrows", "fail", "verify", "verifyNoInteractions", "verifyNoMoreInteractions"}
            has_expectation_attribute = "expected" in raw and "@Test" in raw
            assumes = names & ASSUME_CALLS

            literal_true = False
            for (name, paren, _line) in body_calls:
                if name in ("assertTrue", "assertFalse"):
                    inner = args_text(unit.toks, paren).replace(" ", "")
                    if inner in ("(true)", "(1==1)", "(false)", "(1>2)"):
                        literal_true = True

            if not assertions and not (names & expects) and not has_expectation_attribute:
                stats["no_assert"] += 1
                counter += 1
                findings.append(Finding(
                    hid=f"HE4-{counter:04d}", shape=4, category="no-assertion", severity="HIGH",
                    confidence="MED", file=unit.rel, line=m.line,
                    member=f"{m.owner.split('.')[-1]}#{m.name}", kind="method", owner=m.owner,
                    evidence="方法体里没有 assert / verify / expectThrows",
                    why_hidden=("用例没有断言就等于「跑通没抛异常」——测的是不崩，不是测试行为；"
                                "闸门把它算作通过，功能坏了它也是绿。"),
                    uncertainty="可能把断言藏在调用的私有辅助方法里，需看调用链。",
                    snippet=snippet(unit, m.line, 3)))
            elif assertions and assertions <= NULL_ONLY_CALLS:
                stats["null_only"] += 1
                counter += 1
                findings.append(Finding(
                    hid=f"HE4-{counter:04d}", shape=4, category="null-only-assert", severity="MED",
                    confidence="MED", file=unit.rel, line=m.line,
                    member=f"{m.owner.split('.')[-1]}#{m.name}", kind="method", owner=m.owner,
                    evidence="只断言非空：" + ",".join(sorted(assertions)),
                    why_hidden="只检查「拿到了东西」不检查「拿到了什么」：返回错的对象、错的数量都不会红。",
                    uncertainty="",
                    snippet=snippet(unit, m.line, 3)))

            if literal_true:
                counter += 1
                findings.append(Finding(
                    hid=f"HE4-{counter:04d}", shape=4, category="assert-true-literal", severity="HIGH",
                    confidence="HIGH", file=unit.rel, line=m.line,
                    member=f"{m.owner.split('.')[-1]}#{m.name}", kind="method", owner=m.owner,
                    evidence="assertTrue(true) 一类恒真断言",
                    why_hidden="恒真断言让用例永远绿，却留着一个看起来有覆盖的名字。",
                    uncertainty="",
                    snippet=snippet(unit, m.line, 3)))

            if assumes:
                for (name, paren, _line) in body_calls:
                    if name not in ASSUME_CALLS:
                        continue
                    has_reason = any(t.kind == "str" for t in unit.toks[paren:stmt_end(unit.toks, paren, m.body_end)])
                    counter += 1
                    findings.append(Finding(
                        hid=f"HE4-{counter:04d}", shape=4, category="assume-skip",
                        severity="LOW" if has_reason else "MED",
                        confidence="HIGH", file=unit.rel, line=m.line,
                        member=f"{m.owner.split('.')[-1]}#{m.name}", kind="method", owner=m.owner,
                        evidence="跳过条件 " + name + ("（带原因）" if has_reason else "（无原因）"),
                        why_hidden=("assume 不满足时用例被跳过、报告仍是绿：环境不达标时这条覆盖等于不存在，"
                                    "聚合报表里看不出今天少跑了什么。"),
                        uncertainty=("带原因的跳过是本仓库的既定做法（javadoc 写明不静默通过），"
                                     "价值只在于聚合口径仍算通过。" if has_reason else
                                     "没有原因串，跳过时无从知道为什么。"),
                        snippet=snippet(unit, m.line, 3)))
                    break

            for a in (m.anno_raw or ()):
                if a.startswith(SOURCE_ANNOTATIONS) and "{}" in a.replace(" ", ""):
                    counter += 1
                    findings.append(Finding(
                        hid=f"HE4-{counter:04d}", shape=4, category="empty-parameter-source",
                        severity="HIGH", confidence="HIGH", file=unit.rel, line=m.line,
                        member=f"{m.owner.split('.')[-1]}#{m.name}", kind="method", owner=m.owner,
                        evidence=a[:70],
                        why_hidden="参数化用例的参数源是空集合：零个用例等于零覆盖，但报告里它是通过。",
                        uncertainty="",
                        snippet=snippet(unit, m.line, 3)))

    stats["files"] = sum(1 for u in units if u.is_test)
    return findings, skipped, dict(stats)

# ---------------------------------------------------------------------------
# 形态 5：承诺与实现的缺口（拒绝码台账 / 弃权密度）
# ---------------------------------------------------------------------------

CODE_ENUM_HINTS = ("Code", "Refusal", "Gap", "Exit", "Status", "Reason")

# 全大写 + 至少一个下划线：拒绝码的形态（"MOD_METADATA_AMBIGUOUS" / "CLS-006" 不算）
CODE_NAME_RE = re.compile(r"^[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)+$")

# 只有出现在这些调用/构造里的全大写字面量才算「码」，否则只是日志键一类的常量
CODE_SITE_HINTS = ("refus", "reject", "gap", "degrad", "code", "failur", "fatal", "exit")


def code_site_callee(unit: Unit, tok_index: int) -> str:
    toks = unit.toks
    opener = enclosing_opener(toks, tok_index)
    if opener < 0 or toks[opener].text != "(":
        return ""
    if opener >= 1 and toks[opener - 1].kind == "id":
        return toks[opener - 1].text
    return ""


# 拒绝必须指条款（仓规 1），所以条款号是「这条字面量是拒绝码」的独立证据，与调用名无关。
CLAUSE_LITERAL_RE = re.compile(r"^CLS-\d+$")

# 这几个工厂的第一个实参就是拒绝码，调用点不带条款字面量也不带拒绝语义词
# （`new Draft("CODE", …)` 的条款在第三个实参、`new Issue("CODE", …)` 根本没有）。
CODE_FACTORY_NAMES = ("Draft", "Issue", "modDefect")

CODE_SITE_REASONS = ("callee-hint", "factory", "clause-citation")


def code_site(unit: Unit, tok_index: int) -> str:
    """该字面量是不是拒绝码的产出点：返回识别依据，不是则返回空串。

    只看调用实参里的**第一个**字符串字面量，同一调用里的正文、条款号不会顶替码位。
    依据有三种：调用名带拒绝语义；字面量是码工厂的第一个实参；该调用同时带着条款号。
    只按调用名判会把 `new Draft("CODE", …)` 这类构造点整片漏掉——漏掉的码在台账里
    直接消失，看起来像「没有这个码」，而不是「我们没认出这个位置」。
    """
    callee = code_site_callee(unit, tok_index)
    if any(h in callee.lower() for h in CODE_SITE_HINTS):
        return "callee-hint"
    toks = unit.toks
    opener = enclosing_opener(toks, tok_index)
    if opener < 0 or toks[opener].text != "(":
        return ""
    close = match_pair(toks, opener)
    first_str = next((k for k in range(opener + 1, close) if toks[k].kind == "str"), -1)
    if first_str != tok_index:
        return ""
    if callee in CODE_FACTORY_NAMES:
        return "factory"
    if any(toks[k].kind == "str" and CLAUSE_LITERAL_RE.match(toks[k].text.strip('"'))
           for k in range(opener, close)):
        return "clause-citation"
    return ""


def const_refs(name: str, decl, units: list[Unit]) -> int:
    """常量码在声明之外被引用的次数。

    正确的形态是「产出点写常量名」，那样码位里没有字面量，台账只看字面量就会把
    「登记且在用」的码误判成「声明了从不产出」。所以常量的引用数要单独数。
    """
    if decl is None:
        return 0
    rel, line, _t = decl
    n = 0
    for unit in units:
        if unit.is_test:
            continue
        for t in unit.toks:
            if t.kind == "id" and t.text == name and not (unit.rel == rel and t.line == line):
                n += 1
    return n


def code_site_coverage(units: list[Unit]) -> dict:
    """码位识别覆盖：全大写字面量里认出了多少码位、按哪种依据、还剩多少没认出来。"""
    reasons = collections.Counter()
    unrecognized = collections.Counter()
    for unit in units:
        if unit.is_test:
            continue
        for i, t in enumerate(unit.toks):
            if t.kind != "str":
                continue
            body = t.text.strip('"')
            if not CODE_NAME_RE.match(body):
                continue
            reason = code_site(unit, i)
            if reason:
                reasons[reason] += 1
            else:
                unrecognized[body] += 1
    return {"recognized": sum(reasons.values()), "by_reason": dict(reasons),
            "unrecognized_sites": sum(unrecognized.values()),
            "unrecognized_names": len(unrecognized)}


def abstain_sites(unit: Unit):
    """文件里所有 `@ExplicitAbstain(...)` 出现点：[(行, 条款, 理由长度)]。

    直接按 token 找，不依赖它挂在成员还是类上——这样类级、方法级、参数级都不会漏。
    """
    toks = unit.toks
    out = []
    for i in range(len(toks) - 1):
        if toks[i].text != "@" or toks[i + 1].text != "ExplicitAbstain":
            continue
        clause, reason_len = "", 0
        j = i + 2
        if j < len(toks) and toks[j].text == "(":
            close = match_pair(toks, j)
            for k in range(j, close):
                if toks[k].kind == "str":
                    body = toks[k].text.strip('"')
                    if CODE_NAME_RE.match(body) or re.match(r"^[A-Z]{2,}-\d+$", body):
                        clause = clause or body
                    else:
                        reason_len = max(reason_len, len(body))
        out.append((toks[i].line, clause, reason_len))
    return out


def code_ledger(units: list[Unit], indexes: dict, strings) -> dict:
    """按码聚合：谁声明、谁产出、谁只登记。返回 {code: {...}}。"""
    ledger = collections.defaultdict(lambda: {"decl": None, "const": None, "sites": [],
                                              "enum_used": 0, "enum_registered": 0})

    for unit in units:
        if unit.is_test:
            continue
        for t in unit.types:
            if t.kind != "enum" or not any(h in t.name for h in CODE_ENUM_HINTS):
                continue
            for m in unit.members:
                if m.kind != "enum_const" or m.owner != t.fqn:
                    continue
                entry = ledger[m.name]
                entry["decl"] = (unit.rel, m.line, t.name)

    # String 常量形式的码表：`public static final String X = "X";` —— 名字与取值一致才算码常量。
    # 只看枚举会把这类码表整片当成「没有声明」，于是「常量已登记、产出点却写裸串」这个形态看不见。
    for unit in units:
        if unit.is_test:
            continue
        for m in unit.members:
            if m.kind != "field" or not m.static_final or not CODE_NAME_RE.match(m.name):
                continue
            if m.init_start < 0 or m.init_end <= m.init_start:
                continue
            init = unit.toks[m.init_start:m.init_end]
            if len(init) != 1 or init[0].kind != "str" or init[0].text.strip('"') != m.name:
                continue
            entry = ledger[m.name]
            if entry["const"] is None:
                entry["const"] = (unit.rel, m.line, m.owner.split(".")[-1])

    unit_by_rel = {u.rel: u for u in units}
    main_rels = [u.rel for u in units if not u.is_test]
    for code, entry in ledger.items():
        if entry["decl"] is None:
            continue
        used, registered, _commented, _in_tests = enum_usage(
            code, entry["decl"][0], main_rels, [], indexes, unit_by_rel)
        entry["enum_used"], entry["enum_registered"] = used, registered

    for unit in units:
        for i, t in enumerate(unit.toks):
            if t.kind != "str":
                continue
            body = t.text.strip('"')
            if not CODE_NAME_RE.match(body):
                continue
            reason = code_site(unit, i)
            if not reason:
                continue
            # 测试里的构造点只作产出证据，不足以支撑「产品会产出」的判断
            if unit.is_test and reason != "callee-hint":
                continue
            ledger[body]["sites"].append((unit.rel, t.line, unit.is_test))
    return ledger


def shape5(units: list[Unit], indexes: dict, strings):
    findings: list[Finding] = []
    skipped = collections.Counter()
    counter = 0

    # ---- 5a 拒绝码台账：未登记的码（只在字符串里出现，没有码表条目） ----
    ledger = code_ledger(units, indexes, strings)
    ledger_report = []
    for code, entry in sorted(ledger.items()):
        product_sites = [s for s in entry["sites"] if not s[2]]
        test_sites = [s for s in entry["sites"] if s[2]]
        decl = entry["decl"] or entry["const"]
        if decl is None and not product_sites:
            continue
        if entry["decl"] is not None:
            verdict = ("declared-only" if entry["enum_used"] == 0 and not product_sites
                       else ("two-sources" if entry["enum_used"] == 0 else "ok"))
        elif entry["const"] is not None:
            # 常量形态的码表：产出点写裸串，常量与产出点就各说各话（改名只改一处会漂移）
            if product_sites:
                verdict = "const-drift"
            elif const_refs(code, entry["const"], units):
                verdict = "ok"
            else:
                verdict = "const-only"
        else:
            verdict = "unregistered"
        ledger_report.append({
            "code": code,
            "declared_at": (f'{decl[0]}:{decl[1]}' if decl else None),
            "declaring_type": decl[2] if decl else None,
            "declaration_kind": ("enum" if entry["decl"] is not None
                                 else ("const" if entry["const"] is not None else None)),
            "produced_at": [f"{f}:{ln}" for (f, ln, _t) in product_sites][:3],
            "produced_in_tests": len(test_sites),
            "verdict": verdict,
        })
        if verdict == "unregistered":
            counter += 1
            first = product_sites[0]
            unit = next(u for u in units if u.rel == first[0])
            findings.append(Finding(
                hid=f"HE5-{counter:04d}", shape=5, category="unregistered-code", severity="MED",
                confidence="HIGH", file=first[0], line=first[1], member=code, kind="code",
                owner=unit.package, evidence=f'"{code}" 出现在这里，但没有任何码表声明它',
                why_hidden=("这个拒绝码只在字符串里存在，没有码表条目：按码聚合的报表会把它算成"
                            "「未登记码」，改名、统计、文档都不会跟着它走。"),
                uncertainty="若码表是动态构造（按前缀扫描）或登记在资源文件里，本工具看不到。",
                snippet=snippet(unit, first[1], 3)))

    # ---- 5b 弃权密度 ----
    per_file = []
    for unit in units:
        if unit.is_test:
            continue
        sites = abstain_sites(unit)
        if not sites:
            continue
        clauses = sorted({c for (_l, c, _r) in sites if c})
        per_file.append({"file": unit.rel, "count": len(sites),
                         "clauses": clauses,
                         "lines": [s[0] for s in sites]})
        for (line, clause, reason_len) in sites:
            if reason_len < 8:
                counter += 1
                findings.append(Finding(
                    hid=f"HE5-{counter:04d}", shape=5, category="abstain-without-reason",
                    severity="HIGH", confidence="HIGH", file=unit.rel, line=line,
                    member=f"@ExplicitAbstain({clause or '无条款'})", kind="abstain",
                    owner=unit.package,
                    evidence=f"理由长度 {reason_len} 字符",
                    why_hidden=("弃权没有可读理由，等于给闸门开了一个无记名的口子："
                                "后来者看不出这是「改不掉」还是「懒得改」。"),
                    uncertainty="",
                    snippet=snippet(unit, line, 3)))
        if len(sites) >= 3:
            counter += 1
            findings.append(Finding(
                hid=f"HE5-{counter:04d}", shape=5, category="abstain-density", severity="MED",
                confidence="HIGH", file=unit.rel, line=sites[0][0],
                member=f"{unit.rel.split('/')[-1]}（{len(sites)} 处弃权）", kind="abstain",
                owner=unit.package,
                evidence=f"条款 {', '.join(clauses[:5]) or '未标注'}",
                why_hidden=("这个文件的静默形态主要靠弃权压住，而不是靠改代码消除："
                            "弃权密度高的文件，闸门对它是「信任」而不是「检查」。"),
                uncertainty="若这些形态确属外部约定（ASM 回调、ClassLoader 父类为 null），属正常。",
                snippet=snippet(unit, sites[0][0], 3)))

    per_file.sort(key=lambda x: -x["count"])
    stats = {
        "ledger": ledger_report,
        "coverage": code_site_coverage(units),
        "abstain_files": per_file,
        "abstain_total": sum(x["count"] for x in per_file),
    }
    skipped["测试文件里的码字符串（只作产出证据，不单独报）"] += sum(
        1 for u in units if u.is_test for t in u.toks if t.kind == "str" and CODE_NAME_RE.match(t.text.strip('"')))
    return findings, skipped, stats

# ---------------------------------------------------------------------------
# 主流程
# ---------------------------------------------------------------------------

SHAPES = {
    1: "已定义但无人消费（方法/字段/枚举常量 0 外部引用）",
    2: "桩与占位（无条件返回默认值、返回空集合、占位异常、空集合承载字段、注解元素不读却返回常量）",
    4: "测试假绿（@Disabled、无断言、恒真断言、只断言非空、assume 跳过、空参数源）",
    5: "承诺与实现的缺口（拒绝码按码聚合台账、@ExplicitAbstain 密度与无理由弃权）",
    8: "输入形态与判据不匹配时静默跳过（读文本/读表格后对认不出的行 continue，且无失败路径）",
}


def collect_units(root: str):
    units, skipped_files = [], []
    for base, is_test in ((os.path.join(root, "src", "main", "java"), False),
                          (os.path.join(root, "src", "test", "java"), True)):
        if not os.path.isdir(base):
            skipped_files.append({"file": base, "reason": "目录不存在"})
            continue
        for dirpath, _dirs, files in os.walk(base):
            for fn in sorted(files):
                if not fn.endswith(".java"):
                    continue
                path = os.path.join(dirpath, fn)
                rel = os.path.relpath(path, root).replace("\\", "/")
                try:
                    units.append(parse_unit(path, rel, is_test))
                except Exception as exc:  # 解析失败必须显式记账，不许静默跳过
                    skipped_files.append({"file": rel, "reason": f"解析异常: {exc}"})
    return units, skipped_files


def _squeeze_ws(text: str) -> str:
    """把连续空白压成一个空格。

    定位比对回答的是「这一行说的是不是同一处位置」，而空白的多少不改变位置：源码里
    `return  false;`（两个空格）与证据里的 `return false;`（一个空格）是同一处。
    按原始字节比会把扫描器自己判成「指错行」（实测 `HE2-0347`），于是整份报告因为一条
    空白差异被工具自己的契约判成不可采信——**收窄的是比对形态，不是发现规则**。
    """
    return re.sub(r"\s+", " ", text).strip()


def verify_locations(units: list[Unit], findings: list[Finding]) -> list[dict]:
    """每条命中的行必须真的含该成员名——指错位置比漏报更动摇信任，所以做成硬校验。"""
    by_rel = {u.rel: u for u in units}
    bad = []
    for f in findings:
        unit = by_rel.get(f.file)
        simple = f.member.split("#")[-1]
        if unit is None or not (0 < f.line <= len(unit.lines)):
            bad.append({"hid": f.hid, "file": f.file, "line": f.line, "reason": "文件或行不存在"})
            continue
        raw = unit.lines[f.line - 1]
        if f.kind == "abstain":
            if "ExplicitAbstain" not in raw:
                bad.append({"hid": f.hid, "file": f.file, "line": f.line,
                            "reason": f"该行不含 @ExplicitAbstain：{raw.strip()[:60]}"})
            continue
        evidence = f.evidence.replace("…", "").strip()
        # 形态 2 指在 return / throw 那一行，证据可能被截断，所以按前缀比对；
        # 比对前两侧都压空白（见 `_squeeze_ws`），否则 `return  false;` 这种双空格会被判成指错行。
        squeezed_raw = _squeeze_ws(raw)
        squeezed_evidence = _squeeze_ws(evidence)
        hit = simple in raw or (len(evidence) >= 6 and squeezed_evidence[:25] in squeezed_raw)
        # 形态 8 指在 `continue` / `if (m.matches())` 那一行，成员名按设计不在那一行上：
        # 改成「同一段片段里出现过成员名」——仍然排掉指错位置，但不逼着判据挤进同一行。
        if not hit and f.category == "silent-skip":
            snippet = "\n".join(f.snippet or [])
            hit = simple in snippet or simple in raw
        if not hit:
            bad.append({"hid": f.hid, "file": f.file, "line": f.line,
                        "reason": f"该行既不含 {simple} 也不含证据 {evidence[:40]}：{raw.strip()[:60]}"})
    return bad


def win_path(p: str) -> str:
    """MSYS/Git-Bash 传进来的 /c/Users/... 在 Windows Python 下会被当成相对路径，
    这里统一转成 C:/Users/...，免得报告写到一个不存在的目录里去。"""
    if os.name == "nt" and re.match(r"^/[a-zA-Z]/", p):
        return f"{p[1]}:{p[2:]}"
    return p


def finding_key(f) -> str:
    """基线的稳定键：不含行号，代码移位不算回归，换名/换类别才算。"""
    return f"S{f.shape}|{f.category}|{f.file}|{f.member}"


def tool_sha():
    """本工具自己的内容指纹：口径里必须写死它，否则「换了工具」与「产品变差」分不开。"""
    try:
        import hashlib
        with open(os.path.abspath(__file__), "rb") as fh:
            return hashlib.sha256(fh.read()).hexdigest()[:12]
    except OSError:
        return "unknown"


def build_baseline(findings, meta) -> dict:
    highs = sorted((x for x in findings if x.severity == "HIGH"),
                   key=lambda x: finding_key(x))
    return {
        "meta": {
            "tool_version": TOOL_VERSION,
            "tool_sha": tool_sha(),
            "sha": meta["sha"],
            "branch": meta["branch"],
            "created_at": meta["scanned_at"],
            "shapes": meta["shapes"],
            "shim_prefix_version": SHIM_PREFIX_VERSION,
            "shim_prefixes": list(SHIM_PREFIXES),
            "measured_high": len(highs),
            "note": ("HIGH 桶基线：新增 HIGH = 回归，消失 HIGH = 修复。键不含行号。"
                     "一个基线一个口径——口径（工具 sha + 形态集合 + 垫片前缀表版本）不同的两个数不许直接相减，"
                     "只在同口径的两棵树之间比，跨口径只比「同一棵树在旧口径下的数」。"),
        },
        "entries": [
            {"key": finding_key(x), "shape": x.shape, "category": x.category,
             "file": x.file, "member": x.member, "line": x.line}
            for x in highs
        ],
    }


def baseline_scope_mismatch(baseline) -> list:
    """口径不一致就明说：工具 sha、形态集合、垫片前缀表版本，三样逐个比。"""
    meta = baseline.get("meta") or {}
    notes = []
    if meta.get("tool_sha") and meta["tool_sha"] != tool_sha():
        notes.append(f"工具 sha 不同（基线 {meta['tool_sha']} → 本次 {tool_sha()}）")
    if meta.get("shim_prefix_version") and meta["shim_prefix_version"] != SHIM_PREFIX_VERSION:
        notes.append(f"垫片前缀表版本不同（基线 v{meta['shim_prefix_version']} → 本次 v{SHIM_PREFIX_VERSION}）")
    if meta.get("shapes") and set(meta["shapes"]) != set(SHAPES):
        notes.append(f"形态集合不同（基线 {meta['shapes']} → 本次 {sorted(SHAPES)}）")
    return notes


def compare_baseline(findings, baseline) -> dict:
    old = {e["key"]: e for e in baseline.get("entries", [])}
    base_shapes = set(baseline.get("meta", {}).get("shapes") or [1, 2])
    cur = {finding_key(x): x for x in findings
           if x.severity == "HIGH" and x.shape in base_shapes}
    outside = [x for x in findings if x.severity == "HIGH" and x.shape not in base_shapes]
    added = [cur[k] for k in sorted(set(cur) - set(old))]
    removed = [old[k] for k in sorted(set(old) - set(cur))]
    return {
        "baseline_sha": baseline.get("meta", {}).get("sha", "?"),
        "scope_notes": baseline_scope_mismatch(baseline),
        "baseline_total": len(old),
        "current_total": len(cur),
        "regressions": [
            {"key": finding_key(x), "file": x.file, "member": x.member,
             "category": x.category, "line": x.line}
            for x in added
        ],
        "fixed": removed,
        "outside_baseline": [
            {"file": x.file, "member": x.member, "category": x.category, "shape": x.shape}
            for x in outside
        ],
    }


def render_baseline_section(diff: dict) -> list:
    out = ["## 7. 与基线的差（HIGH 桶闸门）", ""]
    # 口径不一致时，diff 本身没有意义：先说清楚，再列数。
    for note in diff.get("scope_notes") or []:
        out.append(f"- **口径不同：{note}** —— 这一节的差不能直接当回归/修复读，"
                   "只能拿「同一棵树在旧口径下的数」来比。")
    out.append(f"- 基线来自 `{diff['baseline_sha'][:8]}`（工具 sha 与口径写在基线文件的 meta 里），"
               f"共 {diff['baseline_total']} 条 HIGH；"
               f"本次 {diff['current_total']} 条。口径：垫片前缀表 **v{SHIM_PREFIX_VERSION}**"
               f"（{len(SHIM_PREFIXES)} 条前缀）——换了前缀表，HIGH 数会整体平移，"
               "比数之前先比这个版本号。")
    if diff["regressions"]:
        out.append(f"- **新增 HIGH {len(diff['regressions'])} 条 = 回归**（按类别）：")
        out.append("")
        counts = collections.Counter(x["category"] for x in diff["regressions"])
        out.append("| 类别 | 条数 | 含义 |")
        out.append("| --- | --- | --- |")
        explain = {
            "unconsumed": "声明了但全仓没人用",
            "test-only": "产品路径没接线、只有测试调",
            "write-only-field": "字段只写不读",
            "registered-only": "码只登记、从不产出",
            "class-unused": "整类在 src/main 里无人调用",
            "class-test-only": "整类只在测试里出现",
            "class-by-name": "整类只按字符串类名装载（假缺陷，留痕不判死）",
            "stub-return": "方法体恒值",
            "stub-empty-collection": "方法体恒返回空集合",
            "annotation-constant": "收了注解元素却不读",
            "placeholder-throw": "占位异常",
            "abstain-without-reason": "弃权无理由",
            "no-assertion": "测试无断言",
            "assert-true-literal": "恒真断言",
            "empty-parameter-source": "参数源为空",
        }
        for cat, n in counts.most_common():
            out.append(f"| {cat} | {n} | {explain.get(cat, '')} |")
        out.append("")
        out.append("| 位置 | 成员 | 类别 |")
        out.append("| --- | --- | --- |")
        for x in diff["regressions"]:
            out.append(f"| `{x['file']}:{x['line']}` | `{x['member']}` | {x['category']} |")
    else:
        out.append("- 没有新增 HIGH：没有回归。")
    if diff["fixed"]:
        out.append("")
        out.append(f"- 已消失 {len(diff['fixed'])} 条（修复或改名，需人工确认是哪一种）：")
        out.append("")
        for x in diff["fixed"]:
            out.append(f"  - `{x['file']}` · `{x['member']}` · {x['category']}")
    out.append("")
    return out


def git_info(root: str):
    try:
        sha = subprocess.run(["git", "-C", root, "rev-parse", "HEAD"],
                             capture_output=True, text=True, timeout=20).stdout.strip()
        br = subprocess.run(["git", "-C", root, "rev-parse", "--abbrev-ref", "HEAD"],
                            capture_output=True, text=True, timeout=20).stdout.strip()
        return sha or "unknown", br or "unknown"
    except Exception:
        return "unknown", "unknown"


SHIM_API_ORIGINS = ("unconsumed", "placeholder-throw", "weak-ref-only")


SHIM_ROUTED_CATEGORIES = (
    "unconsumed", "test-only", "placeholder-throw", "stub-return", "stub-empty-collection",
    "registered-only",
    "unsupported-throw", "empty-collection-field", "class-unused", "class-test-only",
    "annotation-constant", "template-default",
)


def apply_shim_prefix(findings):
    """垫片前缀下的条目统一并入 shim-api：进 3b，不进 HIGH，但一条都不删。

    为什么要在收口处统一做，而不是每个形态各写一遍：漏写一处，那个形态就会在下一次扫描里
    以「新增 HIGH」的样子出现，人肉再扣一遍——今天的 `EventFactory#isProfilingEnabled`
    就是这么冒出来的（它是垫片里明写「没实现」的假值返回，按口径属于「本次放弃的能力」）。
    """
    for f in findings:
        if f.category == "shim-api" or not any(f.file.startswith(p) for p in SHIM_PREFIXES):
            continue
        if f.category in SHIM_ROUTED_CATEGORIES:
            f.origin_category = f.category
            f.category = "shim-api"
            f.severity = "LOW"
            f.confidence = "HIGH"


def shim_api_counts(findings, units):
    """垫片一节的固定三数。每轮只报这一行：总条数看不出垫片是在长大还是在烂。"""
    shim = [x for x in findings if x.category == "shim-api"]
    by_origin = collections.Counter(x.origin_category or "unconsumed" for x in shim)
    triple = {k: by_origin.get(k, 0) for k in SHIM_API_ORIGINS}
    empty = [p for p in SHIM_PREFIXES if not any(u.rel.startswith(p) for u in units)]
    return {
        **triple,
        "total": len(shim),
        "empty_prefixes": empty,
        "line": (f"3b 垫片：unconsumed {triple['unconsumed']} / "
                 f"placeholder-throw {triple['placeholder-throw']} / "
                 f"weak-ref-only {triple['weak-ref-only']}"
                 f"（合计 {len(shim)}，均不进 HIGH）"),
    }


def render_markdown(report) -> str:
    meta = report["meta"]
    f = report["findings"]
    out = []
    out.append("# 隐藏错误审计报告")
    out.append(f"- 扫描器：`tools/audit/hidden_audit.py` v{meta['tool_version']}"
               f"（工具 sha `{tool_sha()}`，垫片前缀表 v{meta.get('shim_prefix_version', 0)}）")
    out.append(f"- 扫描对象：`{meta['root']}` @ `{meta['sha'][:8]}`（分支 `{meta['branch']}`）")
    out.append(f"- 扫描时间：{meta['scanned_at']}")
    out.append(f"- 规模：`src/main/java` {meta['files_main']} 个文件、`src/test/java` "
               f"{meta['files_test']} 个文件，共 {meta['loc']} 行、{meta['tokens']} 个 token")
    out.append(f"- 形态：{meta['shapes_desc']}")
    files_by_prefix = meta.get("shim_prefix_files") or {}
    prefix_bits = []
    for pfx in (meta.get("shim_prefixes") or []):
        n = files_by_prefix.get(pfx, 0)
        short = pfx.split("src/main/java/")[-1]
        prefix_bits.append(f"`{short}`({n} 文件)" if n else f"`{short}`(**空豁免**)")
    out.append(f"- 垫片前缀表 **v{meta.get('shim_prefix_version', 0)}**"
               f"（{len(prefix_bits)} 条）：" + "、".join(prefix_bits)
               + "；该前缀下的 public 成员只由模组字节码消费，列「垫片 API」一节，不进 HIGH。"
               "空豁免的前缀不计入豁免面，只是预留——不许拿它当挡箭牌")
    out.append("- **零引用类结论的固定盲区**：按**字符串类名**反射/`ServiceLoader` 装载的类，"
               "扫描器看不到（实例：`host/builtin/TitleScreenHook` 由 `InjectionWiring` 里的字符串装载，"
               "报 `class-unused` 是假缺陷）。这一条固定写在这里，不再每次口头解释——"
               "看到「整类 0 引用」时先搜一遍字符串类名，再当真缺陷。")
    out.append("")

    def bucket(sev):
        return [x for x in f if x["severity"] == sev]

    out.append("## 0. 结论\n")
    out.append(f"命中 {len(f)} 条：HIGH {len(bucket('HIGH'))} / MED {len(bucket('MED'))} / "
               f"LOW {len(bucket('LOW'))}。按「是否会被现有 staticCheck 抓到」分组：\n")
    out.append("| 组 | 条数 | 说明 |")
    out.append("| --- | --- | --- |")
    out.append(f"| **现有 staticCheck 抓不到（本工具独有）** | {len(f)} | "
               "这两类都不在 SC001–SC007 的判据里：那七条只看 catch 空吞、null/Optional 守卫静默退出、"
               "sealed 失败分支未消费，既不统计成员引用次数，也不看无条件返回的默认值 |")
    out.append("| 与 SC001–SC007 重叠 | 0 | 无重复判定 |\n")

    def table(rows):
        t = ["| ID | 严重度 | 置信 | 位置 | 成员 | 外部引用 | 其中 owner 限定 | 本文件 | 测试 | 同名类型数 | 类别 |",
             "| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |"]
        for x in rows:
            t.append(f"| {x['hid']} | {x['severity']} | {x['confidence']} | "
                     f"`{x['file']}:{x['line']}` | `{x['member']}` | {x['refs_main_outside']} | "
                     f"{x['refs_owner_qualified']} | {x['refs_same_file']} | {x['refs_test']} | "
                     f"{x['name_shared_types']} | {x['category']} |")
        return "\n".join(t)

    for sev, title in (("HIGH", "1. HIGH"), ("MED", "2. MED"),
                       ("LOW", "3. LOW（低价值但列出，逐条标不确定度）")):
        rows = bucket(sev)
        if rows:
            out.append(f"## {title}\n")
            out.append(table(rows) + "\n")

    shim = [x for x in f if x["category"] == "shim-api"]
    api = report["meta"]["shim_api"]
    out.append("## 3b. 垫片 API（由模组消费）\n")
    out.append(f"**{api['line']}**\n")
    out.append("这一行固定成三数，每轮只报它——总条数看不出垫片是在长大还是在烂。"
               "这些成员的消费者在仓外的模组字节码里，仓内直接调用反而是缺陷（我们替模组做决定），"
               "所以全部**不进 HIGH**。其中 `placeholder-throw` 就是**本次放弃的能力**（上游有、我们抛 "
               "UnsupportedOperationException），启动摘要要逐条列出，供应消费对账。\n")
    if shim:
        by_file = collections.Counter(x["file"] for x in shim)
        out.append("| 垫片文件 | 条数 |")
        out.append("| --- | --- |")
        for rel, n in by_file.most_common():
            out.append(f"| `{rel}` | {n} |")
        out.append("")
    else:
        out.append("本树没有任何垫片目录，六个前缀全是空豁免：`0 / 0 / 0` 说明的是"
                   "「本树没有垫片面」，不是「垫片没了」，所以这一行必须连根与 commit 一起报。\n")

    out.append("## 4. 逐条证据\n")
    for x in f:
        out.append(f"### {x['hid']} · {x['severity']} · `{x['file']}:{x['line']}`\n")
        out.append(f"- 成员：`{x['member']}`（{x['kind']}，所属 `{x['owner']}`）")
        out.append(f"- 引用：声明文件外强引用 {x['refs_main_outside']} / 声明文件内强引用 "
                   f"{x['refs_same_file']}（另有弱形态 {x['refs_same_weak']}）/ 测试强引用 "
                   f"{x['refs_test']}（另有弱形态 {x['refs_test_weak']}）/ 文件外弱引用 "
                   f"{x['refs_weak_outside']}；其中 owner 限定 {x['refs_owner_qualified']} 条，"
                   f"同名成员分布在 {x['name_shared_types']} 个类型上")
        if x["kind"] == "field":
            out.append(f"- 字段读写：读 {x['reads']} 次 / 写 {x['writes']} 次")
        out.append(f"- 为什么算隐藏：{x['why_hidden']}")
        if x["uncertainty"]:
            out.append(f"- 不确定度：{x['uncertainty']}")
        out.append("- 代码：\n")
        out.append("```java")
        out.extend(x["snippet"])
        out.append("```\n")

    if report.get("baseline_diff"):
        out.extend(render_baseline_section(report["baseline_diff"]))

    s5 = report.get("shape5_stats") or {}
    if s5.get("ledger"):
        ledger = s5["ledger"]
        buckets = collections.Counter(x["verdict"] for x in ledger)
        out.append("## 8. 拒绝码台账（按码聚合，形态 5）")
        out.append("")
        out.append(f"共 {len(ledger)} 个码：码表声明且有枚举使用的 {buckets['ok']} 个；"
                   f"声明了从不产出 {buckets['declared-only'] + buckets['const-only']} 个；"
                   f"枚举登记了但码以字符串产出 {buckets['two-sources']} 个；"
                   f"常量登记了但产出点写裸串 {buckets['const-drift']} 个；"
                   f"**未登记（只有字符串）{buckets['unregistered']} 个**。")
        cov = s5.get("coverage") or {}
        if cov:
            reasons = cov.get("by_reason") or {}
            out.append("")
            out.append(f"码位识别覆盖 {cov['recognized']} 处"
                       f"（调用名带拒绝语义 {reasons.get('callee-hint', 0)}、"
                       f"码工厂首参 {reasons.get('factory', 0)}、"
                       f"调用带条款号 {reasons.get('clause-citation', 0)}）；"
                       f"另有 {cov['unrecognized_sites']} 处全大写字面量"
                       f"（{cov['unrecognized_names']} 个不同名字）没被认作码位，"
                       "多半是 ASM 操作码名、阶段名字一类的常量。"
                       "这个数不下去就说明台账仍会漏码，别把「未登记」当成全量。")
        out.append("")
        unreg = [x for x in ledger if x["verdict"] == "unregistered"]
        if unreg:
            out.append("### 未登记的码（产品会抛，码表里没有）")
            out.append("")
            out.append("| 码 | 首次产出位置 |")
            out.append("| --- | --- |")
            for x in unreg:
                where = x["produced_at"][0] if x["produced_at"] else "?"
                out.append(f"| `{x['code']}` | `{where}` |")
            out.append("")
        declared_only = [x for x in ledger if x["verdict"] in ("declared-only", "const-only")]
        if declared_only:
            out.append("### 声明了却从不产出的码（与形态 1 的 registered-only 同一批）")
            out.append("")
            out.append("| 码 | 声明位置 |")
            out.append("| --- | --- |")
            for x in declared_only:
                out.append(f"| `{x['code']}` | `{x['declared_at']}` |")
            out.append("")
        drift = [x for x in ledger if x["verdict"] == "const-drift"]
        if drift:
            out.append("### 常量登记了，产出点却写裸串（同一码两个来源）")
            out.append("")
            out.append("| 码 | 常量声明 | 裸串产出 |")
            out.append("| --- | --- | --- |")
            for x in drift:
                where = x["produced_at"][0] if x["produced_at"] else "?"
                out.append(f"| `{x['code']}` | `{x['declared_at']}` | `{where}` |")
            out.append("")

    if s5.get("abstain_files"):
        out.append("## 9. @ExplicitAbstain 密度（哪些文件靠弃权通过）")
        out.append("")
        out.append(f"全仓 {s5['abstain_total']} 处弃权，分布在 {len(s5['abstain_files'])} 个文件；"
                   "≥3 处的文件另报 `abstain-density`。")
        out.append("")
        out.append("| 文件 | 处数 | 条款 |")
        out.append("| --- | --- | --- |")
        for x in s5["abstain_files"]:
            out.append(f"| `{x['file']}` | {x['count']} | {', '.join(x['clauses'][:6]) or '未标注'} |")
        out.append("")
    out.append("## 5. 扫描器自身的盲区记账\n")
    out.append("| 跳过的构造 | 条数 |")
    out.append("| --- | --- |")
    for k, v in sorted(report["skipped"].items(), key=lambda kv: -kv[1]):
        out.append(f"| {k} | {v} |")
    out.append("")
    if report["skipped_files"]:
        for item in report["skipped_files"]:
            out.append(f"- 跳过文件 `{item['file']}`：{item['reason']}")
    else:
        out.append(f"- 跳过文件：0（{meta['files_main'] + meta['files_test']} 个 .java 全部完成解析）")
    out.append("")
    out.append("## 6. 已知限制\n")
    for line in report["limitations"]:
        out.append(f"- {line}")
    out.append("")
    return "\n".join(out)


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description="隐藏错误审计器")
    ap.add_argument("--root", default=".", help="仓库根目录")
    ap.add_argument("--out", default=None, help="输出目录（写 hidden-audit.json / .md）")
    ap.add_argument("--shape", default="1,2,4,5", help="要跑的形态，逗号分隔；当前支持 1,2")
    ap.add_argument("--json-only", action="store_true")
    ap.add_argument("--print-md", action="store_true")
    ap.add_argument("--write-baseline", default=None, help="把本次 HIGH 桶写成基线文件")
    ap.add_argument("--tree-sha", default=None,
                    help="扫描对象不是 git 工作树（例如 git archive 导出的目录）时，用它写明被测树的 sha")
    ap.add_argument("--baseline", default=None, help="与基线比对：新增 HIGH 视为回归")
    args = ap.parse_args(argv)

    root = os.path.abspath(win_path(args.root))
    out = win_path(args.out) if args.out else None
    shapes = [int(s) for s in args.shape.split(",") if s.strip()]
    for s in shapes:
        if s not in SHAPES:
            print(f"形态 {s} 尚未实现（已实现：{sorted(SHAPES)}）", file=sys.stderr)
            return 2

    units, skipped_files = collect_units(root)
    if skipped_files:
        # 半扫出来的数不算数：解析失败必须让人看见，而不是混进统计里。
        print(f"FAIL: {len(skipped_files)} 个文件没能解析，本次结果不可用：", file=sys.stderr)
        for item in skipped_files[:10]:
            print(f"  {item['file']}: {item['reason']}", file=sys.stderr)
        return 3
    indexes = {u.rel: classify_refs(u) for u in units}
    findings, skipped, skipped_files2 = [], collections.Counter(), []
    if 1 in shapes:
        f1, s1, _d1 = shape1(units, indexes)
        findings += f1
        skipped += s1
    if 2 in shapes:
        annotate_types(units)
        _bs, _bf = build_hierarchy(units)
        f2, s2, _d2 = shape2(units, build_children(_bf, _bs), _bf)
        findings += f2
        skipped += s2
    test_stats = {}
    if 4 in shapes:
        f4, s4, test_stats = shape4(units)
        findings += f4
        skipped += s4
    if 8 in shapes:
        f8, s8 = shape8(units)
        findings += f8
        skipped += s8
    shape5_stats = {}
    if 5 in shapes:
        f5, s5, shape5_stats = shape5(units, indexes, string_literal_index(units))
        findings += f5
        skipped += s5

    apply_shim_prefix(findings)
    sev_rank = {"HIGH": 0, "MED": 1, "LOW": 2}
    cat_rank = {"unconsumed": 0, "write-only-field": 1, "test-only": 2, "internal-only": 3,
                "placeholder-throw": 4, "stub-empty-collection": 5, "stub-return": 6,
                "unsupported-throw": 7, "empty-collection-field": 8,
                "annotation-constant": 0, "assert-true-literal": 5, "no-assertion": 6,
                "empty-parameter-source": 7, "disabled-test": 8, "null-only-assert": 9,
                "assume-skip": 10, "template-default": 11, "shim-api": 12,
                "silent-skip": 0,
                "registered-only": 0, "class-unused": 0, "class-test-only": 1,
                "abstain-without-reason": 0, "unregistered-code": 5, "abstain-density": 6}
    findings.sort(key=lambda x: (sev_rank[x.severity], cat_rank.get(x.category, 9), x.file, x.line))

    locate_failures = verify_locations(units, findings)
    shim_api = shim_api_counts(findings, units)
    sha, branch = git_info(root)
    if sha == "unknown" and args.tree_sha:
        sha = args.tree_sha
    report = {
        "meta": {
            "tool_version": TOOL_VERSION,
            "root": root,
            "sha": sha,
            "branch": branch,
            "scanned_at": datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds"),
            "files_main": sum(1 for u in units if not u.is_test),
            "files_test": sum(1 for u in units if u.is_test),
            "loc": sum(len(u.lines) for u in units),
            "tokens": sum(len(u.toks) for u in units),
            "shapes": shapes,
            "shapes_desc": "、".join(f"形态{k}：{SHAPES[k]}" for k in shapes),
            "shim_prefix_version": SHIM_PREFIX_VERSION,
            "shim_prefixes": list(SHIM_PREFIXES),
            "shim_prefix_files": {p: sum(1 for u in units if u.rel.startswith(p)) for p in SHIM_PREFIXES},
            "shim_api": shim_api,
        },
        "findings": [dataclasses.asdict(x) for x in findings],
        "skipped": dict(skipped),
        "test_stats": test_stats,
        "shape5_stats": shape5_stats,
        "skipped_files": skipped_files,
        "locate_failures": locate_failures,
        "limitations": [
            "引用按标识符计数、不做 javac 层名字解析：与成员同名的局部变量会让计数偏大（偏保守，可能漏报），"
            "不会偏小，所以「0 引用」是强结论。",
            "父类型按简单名匹配；索引外的父类型（JDK/第三方）解析不到，这类类里与常见库接口同名的"
            "方法已降到 LOW 置信度并写明原因。",
            "反射、序列化框架、字符串拼出的方法名不算引用；命中里若有这类用法需人工排除。",
            "record 组件访问器、注解类型元素等隐式成员不参与判定（见跳过表条数）。",
            "枚举常量作为 switch 标签算强引用；其它裸名出现算弱引用并降级。",
        ],
    }

    if args.write_baseline:
        baseline = build_baseline(findings, report["meta"])
        path = win_path(args.write_baseline)
        os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
        with open(path, "w", encoding="utf-8") as fh:
            json.dump(baseline, fh, ensure_ascii=False, indent=2)
        print(f"baseline: {len(baseline['entries'])} 条 HIGH 写入 {path}")

    diff = None
    if args.baseline:
        with open(win_path(args.baseline), encoding="utf-8") as fh:
            diff = compare_baseline(findings, json.load(fh))
        base_sha = diff.get("baseline_sha") or ""
        if base_sha and base_sha != sha and not base_sha.startswith("?"):
            diff["scope_notes"] = list(diff.get("scope_notes") or []) + [
                f"基线记在另一棵树上（{base_sha[:8]} → 本次 {sha[:8]}）：差数只作参考，"
                "树不同时先看产品改了什么"]
        report["baseline_diff"] = diff

    md = render_markdown(report)
    if out:
        os.makedirs(out, exist_ok=True)
        with open(os.path.join(out, "hidden-audit.json"), "w", encoding="utf-8") as fh:
            json.dump(report, fh, ensure_ascii=False, indent=2)
        with open(os.path.join(out, "hidden-audit.md"), "w", encoding="utf-8") as fh:
            fh.write(md)

    if locate_failures:
        print(f"FAIL: {len(locate_failures)} 条命中的位置不含对应成员名（扫描器自身缺陷）", file=sys.stderr)
        for item in locate_failures[:10]:
            print(f"  {item['hid']} {item['file']}:{item['line']} {item['reason']}", file=sys.stderr)
        return 4

    if args.json_only:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    elif args.print_md:
        print(md)
    else:
        counts = collections.Counter(x.severity for x in findings)
        cats = collections.Counter(x.category for x in findings)
        print(f"OK: {len(findings)} findings — HIGH {counts['HIGH']} / MED {counts['MED']} / "
              f"LOW {counts['LOW']}")
        print(report["meta"]["shim_api"]["line"])
        for k, v in cats.most_common():
            print(f"  {v:5d}  {k}")
        for k, v in sorted(skipped.items(), key=lambda kv: -kv[1]):
            print(f"  skip {v:5d}  {k}")
        if diff:
            print()
            print(f"baseline: {diff['baseline_total']} → {diff['current_total']} 条 HIGH；"
                  f"新增 {len(diff['regressions'])} / 消失 {len(diff['fixed'])}")
            for note in diff.get("scope_notes") or []:
                print(f"  SCOPE     {note}（跨口径只比同一棵树在旧口径下的数）")
            for x in diff["regressions"]:
                print(f"  REGRESSION {x['file']}:{x['line']} {x['member']} [{x['category']}]")
            for x in diff["fixed"]:
                print(f"  FIXED      {x['file']} {x['member']} [{x['category']}]")

    if diff and diff["regressions"]:
        return 6
    return 0


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.exit(main())
