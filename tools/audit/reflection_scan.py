#!/usr/bin/env python3
"""反射可见性扫描器：模组字节码里的「符号形态字符串」× 符号表。

不做判断，只回答三个问题（2026-11-30 主导者定，UNIM-71 提出）：

1. 语料里有多少件制品含「像原版符号的字符串常量」；
2. 其中多少真的能在映射表里解析（能解析 = 将来改写得动；解析不了 = 记「未验证/未知」，不算缺口）；
3. 按使用面分区统计：`Class.forName` 形态、成员查找形态、`@Mixin(targets=)` 形态、未区分。

口径三条（写死在代码里，不靠人记）：

① **只扫不判**：不输出「支持 / 不支持」的结论，只给「我们看不到的面有多大」。
② **字符串常量 ≠ 反射调用**。只有能证明「这条字符串被当反射实参用」的才进 `reflection-arg`；
   同方法里有反射调用但位置对不上的记 `method-scope`；两者都没有的记 `未区分`。**三类分开计数，不许合并。**
③ 解析不了的记 `unresolved`，不再往下推——「我们解析不到」不是「模组写错了」。

用法：

    python tools/audit/reflection_scan.py --corpus <语料目录> --mapping <索引 jar>[,<索引 jar>...] \
        --out <输出目录>

`--mapping` 收的是按内容寻址的索引 jar（`minecraft-1.20.1-mojmap.jar` / `-intermediary.jar` 这类）：
它们只带类表与成员表，正好当符号表用。找不到索引 jar 时用 `--json-symbols <文件>` 交一份白名单。
"""

from __future__ import annotations

import argparse
import collections
import csv
import json
import os
import re
import struct
import sys
import zipfile

# ---------------- 常量池 / 类文件解析 ----------------

CP_UTF8, CP_CLASS, CP_STRING, CP_INT, CP_FLOAT, CP_LONG, CP_DOUBLE = 1, 7, 8, 3, 4, 5, 6
CP_FIELDREF, CP_METHODREF, CP_INTERFACE, CP_NAMEANDTYPE = 9, 10, 11, 12
CP_METHODHANDLE, CP_METHODTYPE, CP_DYNAMIC, CP_INVOKEDYNAMIC, CP_MODULE, CP_PACKAGE = 15, 16, 17, 18, 19, 20


class Reader:
    def __init__(self, data: bytes):
        self.d = data
        self.i = 0

    def u1(self):
        v = self.d[self.i]
        self.i += 1
        return v

    def u2(self):
        v = struct.unpack_from(">H", self.d, self.i)[0]
        self.i += 2
        return v

    def u4(self):
        v = struct.unpack_from(">I", self.d, self.i)[0]
        self.i += 4
        return v

    def take(self, n):
        v = self.d[self.i:self.i + n]
        self.i += n
        return v

    def skip(self, n):
        self.i += n


def parse_constant_pool(r: Reader):
    count = r.u2()
    utf8 = {}
    str_index = {}
    class_index = {}
    names = {}          # index -> (tag, a, b) 供方法引用解析
    i = 1
    while i < count:
        tag = r.u1()
        if tag == CP_UTF8:
            ln = r.u2()
            utf8[i] = r.take(ln).decode("utf-8", "replace")
        elif tag in (CP_INT, CP_FLOAT):
            r.skip(4)
        elif tag in (CP_LONG, CP_DOUBLE):
            r.skip(8)
            i += 1
        elif tag in (CP_CLASS, CP_STRING, CP_METHODTYPE, CP_MODULE, CP_PACKAGE):
            names[i] = (tag, r.u2(), None)
        elif tag in (CP_FIELDREF, CP_METHODREF, CP_INTERFACE, CP_NAMEANDTYPE, CP_DYNAMIC, CP_INVOKEDYNAMIC):
            a, b = r.u2(), r.u2()
            names[i] = (tag, a, b)
        elif tag == CP_METHODHANDLE:
            a, b = r.u1(), r.u2()
            names[i] = (tag, a, b)
        else:
            raise ValueError(f"未知常量池标签 {tag}")
        i += 1
    for idx, (tag, a, b) in names.items():
        if tag == CP_STRING:
            str_index[idx] = utf8.get(a, "")
        elif tag == CP_CLASS:
            class_index[idx] = utf8.get(a, "")
    return utf8, str_index, class_index, names


REFLECT_CLASS_OWNERS = ("java/lang/Class", "java/lang/ClassLoader", "java/lang/reflect/")
FORNAME = ("forName", "loadClass", "findClass", "defineClass", "findLoadedClass")
MEMBER_LOOKUP = ("getDeclaredMethod", "getMethod", "getDeclaredField", "getField",
                 "getDeclaredConstructor", "getConstructor", "getDeclaredMethods", "getMethods")


def opcode_lengths():
    """返回 (定长表, 变长操作码集合)。只用于线性走一遍找 ldc 与随后的 invoke。"""
    ln = {}
    for op in range(0x00, 0x10):
        ln[op] = 1
    ln[0x10] = 2
    ln[0x11] = 3
    ln[0x12] = 2
    ln[0x13] = 3
    ln[0x14] = 3
    for op in range(0x15, 0x1a):
        ln[op] = 2
    for op in range(0x1a, 0x36):
        ln[op] = 1
    for op in range(0x36, 0x3b):
        ln[op] = 2
    for op in range(0x3b, 0x84):
        ln[op] = 1
    ln[0x84] = 3
    for op in range(0x85, 0x99):
        ln[op] = 1
    for op in range(0x99, 0xa9):
        ln[op] = 3
    ln[0xa9] = 2
    for op in range(0xac, 0xb2):
        ln[op] = 1
    for op in range(0xb2, 0xb9):
        ln[op] = 3
    ln[0xb9] = 5
    ln[0xba] = 5
    ln[0xbb] = 3
    ln[0xbc] = 2
    ln[0xbd] = 3
    ln[0xbe] = 1
    ln[0xbf] = 1
    ln[0xc0] = 3
    ln[0xc1] = 3
    ln[0xc2] = 1
    ln[0xc3] = 1
    ln[0xc5] = 4
    ln[0xc6] = 3
    ln[0xc7] = 3
    ln[0xc8] = 5
    ln[0xc9] = 5
    return ln, {0xaa, 0xab, 0xc4}


OPLEN, VARIABLE = opcode_lengths()
INVOKE_OPS = {0xb6, 0xb7, 0xb8, 0xb9}


def iter_instructions(code: bytes):
    """线性扫一遍字节码，产出 (offset, opcode, payload_index 或 None)。遇到读不懂就停下并报告。"""
    i = 0
    n = len(code)
    while i < n:
        op = code[i]
        if op in VARIABLE:
            if op == 0xc4:                      # wide
                base = code[i + 1] if i + 1 < n else 0
                i += 6 if base == 0x84 else 4
            else:                               # tableswitch / lookupswitch：4 字节对齐
                pad = (4 - ((i + 1) % 4)) % 4
                base = i + 1 + pad
                if op == 0xaa and base + 12 <= n:
                    low = struct.unpack_from(">i", code, base + 4)[0]
                    high = struct.unpack_from(">i", code, base + 8)[0]
                    i = base + 12 + (high - low + 1) * 4
                elif op == 0xab and base + 8 <= n:
                    npairs = struct.unpack_from(">i", code, base + 4)[0]
                    i = base + 8 + npairs * 8
                else:
                    return
            continue
        length = OPLEN.get(op)
        if length is None:
            return
        if op in (0x12, 0x13, 0x14):            # ldc / ldc_w / ldc2_w
            yield (i, op, code[i + 1] if op == 0x12 else struct.unpack_from(">H", code, i + 1)[0])
        elif op in INVOKE_OPS:
            yield (i, op, struct.unpack_from(">H", code, i + 1)[0])
        else:
            yield (i, op, None)
        i += length


def skip_element_value(r: Reader):
    tag = chr(r.u1())
    if tag in "BCDFIJSZs":
        r.skip(2)
    elif tag == "e":
        r.skip(4)
    elif tag == "c":
        r.skip(2)
    elif tag == "@":
        skip_annotation(r)
    elif tag == "[":
        n = r.u2()
        for _ in range(n):
            skip_element_value(r)
    else:
        raise ValueError(f"未知注解元素标签 {tag}")


def skip_annotation(r: Reader):
    r.skip(2)
    n = r.u2()
    for _ in range(n):
        r.skip(2)
        skip_element_value(r)


def parse_annotations(r: Reader, utf8, out):
    """收集类级注解的 (类型, 元素名, 字符串取值)。只认字符串元素，别的原样跳过。"""
    n = r.u2()
    for _ in range(n):
        type_index = r.u2()
        pairs = r.u2()
        for _ in range(pairs):
            name_index = r.u2()
            tag = chr(r.u1())
            if tag == "s":
                out.append((utf8.get(type_index, ""), utf8.get(name_index, ""),
                            utf8.get(r.u2(), "")))
            elif tag == "[":
                # `@Mixin(targets = {…})` 是 String[]：数组里的字符串同样要取出来，
                # 只认标量会把整张 targets 表丢掉（1782 个 mixin 类，一条都没读到）。
                count = r.u2()
                for _ in range(count):
                    for idx in read_strings(r):
                        out.append((utf8.get(type_index, ""), utf8.get(name_index, ""),
                                    utf8.get(idx, "")))
            else:
                skip_element_value_with_tag(r, tag)


def read_strings(r: Reader):
    """从 element_value 里取出所有字符串（递归进数组），别的原样跳过。返回值都是下标。"""
    tag = chr(r.u1())
    if tag == "s":
        return [r.u2()]
    if tag == "[":
        n = r.u2()
        found = []
        for _ in range(n):
            found.extend(read_strings(r))
        return found
    skip_element_value_with_tag(r, tag)
    return []


def skip_element_value_with_tag(r: Reader, tag: str):
    if tag in "BCDFIJSZs":
        r.skip(2)
    elif tag == "e":
        r.skip(4)
    elif tag == "c":
        r.skip(2)
    elif tag == "@":
        skip_annotation(r)
    elif tag == "[":
        n = r.u2()
        for _ in range(n):
            skip_element_value(r)
    else:
        raise ValueError(f"未知注解元素标签 {tag}")


def class_strings_and_uses(data: bytes):
    """返回 (该类所有字符串常量 -> 使用形态列表, 注解里的字符串取值列表)。"""
    r = Reader(data)
    if r.u4() != 0xCAFEBABE:
        return {}, []
    r.skip(4)
    utf8, str_index, class_index, names = parse_constant_pool(r)
    r.skip(2)                                   # access_flags
    r.skip(2)                                   # this_class
    r.skip(2)                                   # super_class
    r.skip(2 * r.u2())                          # interfaces
    for _ in range(r.u2()):                     # fields
        r.skip(6)
        for _ in range(r.u2()):
            r.skip(2)
            r.skip(r.u4())
    method_consts = []
    for _ in range(r.u2()):                     # methods
        r.skip(6)
        uses = []
        for _ in range(r.u2()):
            name = utf8.get(r.u2(), "")
            length = r.u4()
            body = r.take(length)
            if name == "Code":
                br = Reader(body)
                br.skip(4)                      # max_stack / max_locals
                code = br.take(br.u4())
                uses = scan_code(code, names, utf8, str_index)
        method_consts.append(uses)
    annotations = []
    for _ in range(r.u2()):                     # class attributes
        name = utf8.get(r.u2(), "")
        length = r.u4()
        body = r.take(length)
        if name in ("RuntimeVisibleAnnotations", "RuntimeInvisibleAnnotations"):
            parse_annotations(Reader(body), utf8, annotations)
    strings = {}
    for idx, text in str_index.items():
        strings.setdefault(text, [])
    for uses in method_consts:
        for text, how in uses:
            strings.setdefault(text, []).append(how)
    return strings, annotations


def scan_code(code: bytes, names, utf8, str_index):
    """找出「节号字符串 → 使用形态」：reflection-arg / method-scope / 未区分。

    判定只看两步之内：`ldc "x"` 之后紧接着的那次 invoke 是不是反射入口。
    这比「整个方法里有反射调用」强，比完整数据流弱——弱的那部分在报告里标成 method-scope。
    """
    insns = list(iter_instructions(code))
    reflect_in_method = False
    for _off, op, payload in insns:
        if op not in INVOKE_OPS or payload is None:
            continue
        ref = names.get(payload)
        if not ref or ref[0] not in (CP_METHODREF, CP_INTERFACE):
            continue
        owner = str(class_index_of(ref[1], names, utf8))
        name = utf8.get(name_and_type_name(ref[2], names), "")
        if any(owner.startswith(o) for o in REFLECT_CLASS_OWNERS) and (name in FORNAME or name in MEMBER_LOOKUP):
            reflect_in_method = True
    uses = []
    for pos, (off, op, payload) in enumerate(insns):
        if op not in (0x12, 0x13) or payload is None:
            continue
        text = str_index.get(payload)
        if text is None:
            continue
        how = "未区分"
        for _o2, op2, p2 in insns[pos + 1:pos + 4]:
            if op2 not in INVOKE_OPS or p2 is None:
                continue
            ref = names.get(p2)
            if not ref or ref[0] not in (CP_METHODREF, CP_INTERFACE):
                continue
            owner = class_index_of(ref[1], names, utf8)
            callee = utf8.get(name_and_type_name(ref[2], names), "")
            if any(str(owner).startswith(o) for o in REFLECT_CLASS_OWNERS):
                how = "reflection-arg" if (callee in FORNAME or callee in MEMBER_LOOKUP) else "未区分"
                break
        if how == "未区分" and reflect_in_method:
            how = "method-scope"
        uses.append((text, how))
    return uses


def class_index_of(class_idx, names, utf8):
    ref = names.get(class_idx)
    if ref and ref[0] == CP_CLASS:
        return utf8.get(ref[1], "")
    return ""


def name_and_type_name(nat_idx, names):
    ref = names.get(nat_idx)
    if ref and ref[0] == CP_NAMEANDTYPE:
        return ref[1]
    return 0


# ---------------- 「像原版符号的字符串」判据 ----------------

PATTERNS = (
    ("official-class", re.compile(r"^net\.minecraft\.[A-Za-z0-9_.$]+$")),
    ("official-internal", re.compile(r"^net/minecraft/[A-Za-z0-9_$/]+$")),
    ("intermediary-class", re.compile(r"^class_\d+(\$[A-Za-z0-9_]+)?$")),
    ("intermediary-member", re.compile(r"^(field|method)_\d+$")),
    ("srg-member", re.compile(r"^(m|f)_\d+_$")),
    ("descriptor", re.compile(r"^\([\[\]A-Za-z0-9_/$;]*\)[\[\]A-Za-z0-9_/$;]+$")),
    ("owner-dot-member", re.compile(r"^net\.minecraft\.[A-Za-z0-9_.$]+\.[A-Za-z0-9_$]+$")),
    ("owner-slash-member", re.compile(r"^net/minecraft/[A-Za-z0-9_$/]+\.[A-Za-z0-9_$]+$")),
)


def classify(text: str):
    for kind, pat in PATTERNS:
        if pat.match(text):
            return kind
    return None


# ---------------- 符号表 ----------------

SYMBOL_RE = re.compile(r"^[A-Za-z_$][A-Za-z0-9_$]*$")


def load_symbols(paths):
    """从索引 jar 读符号表：类名（两种命名空间）+ 成员名（字段/方法）。"""
    classes = set()
    members = set()
    for path in paths:
        with zipfile.ZipFile(path) as z:
            for entry in z.namelist():
                if not entry.endswith(".class") or entry.startswith("META-INF/versions/"):
                    continue
                data = z.read(entry)
                try:
                    r = Reader(data)
                    if r.u4() != 0xCAFEBABE:
                        continue
                    r.skip(4)
                    utf8, str_index, class_index, names = parse_constant_pool(r)
                    r.skip(2)
                    this_class = r.u2()
                    internal = class_index.get(this_class, "")
                    if internal:
                        classes.add(internal)
                        classes.add(internal.replace("/", "."))
                    r.skip(2)
                    r.skip(2 * r.u2())
                    for _ in range(r.u2()):
                        r.skip(2)
                        nm = utf8.get(r.u2(), "")
                        if nm:
                            members.add(nm)
                        r.skip(2)
                        for _ in range(r.u2()):
                            r.skip(2)
                            r.skip(r.u4())
                    for _ in range(r.u2()):
                        r.skip(2)
                        nm = utf8.get(r.u2(), "")
                        if nm:
                            members.add(nm)
                        r.skip(2)
                        for _ in range(r.u2()):
                            r.skip(2)
                            r.skip(r.u4())
                except Exception:                # 索引 jar 里读到怪类就跳过该类，不中断整表
                    continue
    return classes, members


def resolve(text: str, kind: str, classes, members):
    """能不能在符号表里找到：class/member/none。解析不了不往下推，记 unknown。"""
    if kind in ("official-class", "official-internal", "intermediary-class"):
        return "class" if (text in classes or text.replace(".", "/") in classes) else "none"
    if kind == "intermediary-member":
        return "member" if text in members else "none"
    if kind == "srg-member":
        # 我们没有把 SRG 表随附进符号表：查不到是「没查」，不是「不存在」。
        return "member" if text in members else "unmapped-namespace"
    if kind == "owner-dot-member":
        owner, _, member = text.rpartition(".")
        if owner in classes and member in members:
            return "member"
        return "none"
    if kind == "owner-slash-member":
        owner, _, member = text.rpartition(".")
        if owner in classes and member in members:
            return "member"
        return "none"
    if kind == "descriptor":
        internal = re.findall(r"L([A-Za-z0-9_/$]+);", text)
        if not internal:
            return "none"
        hit = sum(1 for c in internal if c in classes)
        return "class" if hit == len(internal) else ("partial" if hit else "none")
    return "none"


# ---------------- 主流程 ----------------

def scan_jar(path, classes, members):
    rows = []
    with zipfile.ZipFile(path) as z:
        for entry in z.namelist():
            if not entry.endswith(".class") or entry.startswith("META-INF/versions/"):
                continue
            try:
                strings, annotations = class_strings_and_uses(z.read(entry))
            except Exception as exc:               # 解析失败要留痕，不许静默跳过
                rows.append({"cls": entry, "kind": "parse-failure", "text": str(exc)[:120],
                             "bucket": "未区分", "how": "未区分", "resolved": "unknown", "count": 1})
                continue
            mixin = any("spongepowered/asm/mixin/Mixin" in typ for typ, _n, _v in annotations)
            for text, uses in strings.items():
                kind = classify(text)
                if kind is None:
                    continue
                for how in (uses or ["未区分"]):
                    rows.append({"cls": entry, "kind": kind, "text": text,
                                 "bucket": bucket_of(kind, how, text, mixin), "how": how,
                                 "resolved": resolve(text, kind, classes, members), "count": 1})
            for typ, _name, value in annotations:
                if "spongepowered/asm/mixin/Mixin" not in typ:
                    continue
                for piece in [p.strip() for p in re.split(r"[;,]", value) if p.strip()]:
                    kind = classify(piece)
                    if kind is None:
                        continue
                    rows.append({"cls": entry, "kind": kind, "text": piece, "bucket": "mixin-target",
                                 "how": "注解实参", "resolved": resolve(piece, kind, classes, members),
                                 "count": 1})
        rows.extend(scan_mixin_configs(z, classes, members))
    return dedupe(rows)


def scan_mixin_configs(z, classes, members):
    """mixin 配置里的 target：模组的反射面不只写在字节码里，Fabric 侧主要写在 json 里。

    refmap **不算这个面**：它是给混淆名做映射用的辅助数据，不是运行期会被反射的名字。
    """
    rows = []
    for entry in z.namelist():
        low = entry.lower()
        if not low.endswith(".json") or "refmap" in low:
            continue
        if "mixin" not in low:
            continue
        try:
            raw = z.read(entry).decode("utf-8", "replace")
        except Exception as exc:
            rows.append({"cls": entry, "kind": "parse-failure", "text": str(exc)[:120],
                         "bucket": "未区分", "how": "未区分", "resolved": "unknown", "count": 1})
            continue
        for quoted in re.findall(r'"([^"]{3,200})"', raw):
            kind = classify(quoted)
            if kind is None:
                continue
            rows.append({"cls": entry, "kind": kind, "text": quoted, "bucket": "mixin-config",
                         "how": "配置实参", "resolved": resolve(quoted, kind, classes, members),
                         "count": 1})
    return rows


def dedupe(rows):
    """同一条符号在同一个制品里只留一行，但把「几种形态」记进 count。"""
    merged = {}
    for r in rows:
        key = (r["cls"], r["bucket"], r["text"])
        if key in merged:
            merged[key]["count"] += 1
        else:
            merged[key] = dict(r)
    return list(merged.values())


def bucket_of(kind, how, text, mixin):
    if how == "reflection-arg":
        if kind == "descriptor" or re.match(r"^(field|method|m|f)_\d+", text):
            return "member-lookup"
        return "class-forname"
    if how == "method-scope":
        return "method-scope"
    if mixin:
        return "mixin-class-scope"
    return "未区分"


def main(argv=None):
    ap = argparse.ArgumentParser(description="反射可见性扫描：字符串常量 × 符号表")
    ap.add_argument("--corpus", default="", help="语料目录（递归找 *.jar，含嵌套 jar 由调用方先摊平）")
    ap.add_argument("--mapping", default="", help="索引 jar，逗号分隔；它们只带类表与成员表，正好当符号表")
    ap.add_argument("--out", default="", help="输出目录（--selfcheck 时不需要）")
    ap.add_argument("--selfcheck", action="store_true", help="只跑纯函数自证，不扫语料")
    args = ap.parse_args(argv)
    if args.selfcheck:
        return selfcheck()
    if not args.corpus or not args.out:
        ap.error("除了 --selfcheck，必须给 --corpus 与 --out")

    mapping = [p for p in args.mapping.split(",") if p]
    if not mapping:
        sys.stderr.write("没有给 --mapping：符号表为空，所有解析都会记 none（这不是「不存在」，是「没查」）。\n")
    classes, members = load_symbols(mapping) if mapping else (set(), set())

    jars = []
    for base, _dirs, files in os.walk(args.corpus):
        for f in sorted(files):
            if f.endswith(".jar"):
                jars.append(os.path.join(base, f))
    jars.sort()

    os.makedirs(args.out, exist_ok=True)
    tsv_path = os.path.join(args.out, "reflection-visibility.tsv")
    per_artifact = []
    totals = collections.Counter()
    bucket_totals = collections.Counter()
    resolved_totals = collections.Counter()
    with open(tsv_path, "w", encoding="utf-8", newline="") as fh:
        w = csv.writer(fh, delimiter="\t")
        w.writerow(["artifact", "group", "jar_bytes", "class", "kind", "text", "bucket", "how", "resolved", "count"])
        for jar in jars:
            rows = scan_jar(jar, classes, members)
            group = os.path.basename(os.path.dirname(jar))
            size = os.path.getsize(jar)
            with_strings = [r for r in rows]
            if with_strings:
                totals["artifacts_with_candidates"] += 1
            totals["artifacts"] += 1
            for r in with_strings:
                bucket_totals[r["bucket"]] += 1
                resolved_totals[r["resolved"]] += 1
                w.writerow([os.path.basename(jar), group, size, r["cls"], r["kind"], r["text"],
                            r["bucket"], r["how"], r["resolved"], r["count"]])
            per_artifact.append({
                "artifact": os.path.basename(jar), "group": group, "bytes": size,
                "candidates": len(with_strings),
                "buckets": dict(collections.Counter(r["bucket"] for r in with_strings)),
                "resolved": dict(collections.Counter(r["resolved"] for r in with_strings)),
                "distinct_symbols": len({r["text"] for r in with_strings}),
            })

    summary = {
        "corpus": os.path.abspath(args.corpus),
        "symbol_table": {"jars": mapping, "classes": len(classes), "members": len(members)},
        "artifacts": totals["artifacts"],
        "artifacts_with_candidates": totals["artifacts_with_candidates"],
        "candidate_strings": sum(bucket_totals.values()),
        "buckets": dict(bucket_totals),
        "resolved": dict(resolved_totals),
        "per_artifact": sorted(per_artifact, key=lambda a: -a["candidates"]),
        "note": ("只扫不判：本文件不含任何「支持/不支持」结论。`resolved=none` 记「未验证/未知」，"
                 "不许当缺口；`bucket=未区分` 与 `method-scope` 是两种不同的弱证据，不许合并成一个数。"),
    }
    with open(os.path.join(args.out, "reflection-visibility.json"), "w", encoding="utf-8") as fh:
        json.dump(summary, fh, ensure_ascii=False, indent=2)

    print(f"语料 {summary['artifacts']} 件（{summary['artifacts_with_candidates']} 件含候选串）")
    print(f"候选串 {summary['candidate_strings']} 条；分区 {dict(bucket_totals)}")
    print(f"解析 {dict(resolved_totals)}")
    biggest = summary["per_artifact"][0] if summary["per_artifact"] else None
    if biggest:
        print(f"最大一件：{biggest['artifact']}（{biggest['candidates']} 条候选串，"
              f"{biggest['bytes']} 字节，分区 {biggest['buckets']}）")
    print(f"TSV：{tsv_path}")
    return 0


def selfcheck() -> int:
    """纯函数自证：分类与解析的两条判据各给正反两面。不联网、不读语料。"""
    cases = [
        ("net.minecraft.client.Minecraft", "official-class", "class"),
        ("class_310", "intermediary-class", "none"),
        ("method_1551", "intermediary-member", "none"),
        ("m_12345_", "srg-member", "unmapped-namespace"),
        ("(Lnet/minecraft/class_310;)V", "descriptor", "class"),
        ("(Lnet/minecraft/class_310;Lfoo/Bar;)V", "descriptor", "partial"),
        ("(Lfoo/Bar;Lfoo/Baz;)V", "descriptor", "none"),
        ("hello world", None, None),
    ]
    classes = {"net/minecraft/client/Minecraft", "net/minecraft/client/Minecraft".replace("/", "."),
               "net/minecraft/class_310"}
    members = set()
    ok = bad = 0
    for text, want_kind, want_res in cases:
        kind = classify(text)
        if kind != want_kind:
            print(f"  [FAIL] classify({text!r}) → {kind}，期望 {want_kind}")
            bad += 1
            continue
        if want_res is None:
            ok += 1
            continue
        got = resolve(text, kind, classes, members)
        if got != want_res:
            print(f"  [FAIL] resolve({text!r}) → {got}，期望 {want_res}")
            bad += 1
        else:
            ok += 1
    rows = [{"cls": "A", "bucket": "b", "text": "x", "count": 1},
            {"cls": "A", "bucket": "b", "text": "x", "count": 1},
            {"cls": "A", "bucket": "c", "text": "x", "count": 1}]
    merged = dedupe(rows)
    if len(merged) == 2 and any(r["count"] == 2 for r in merged):
        ok += 1
    else:
        print("  [FAIL] dedupe 没有把同制品同形态的重复压成一行（count 应累加）")
        bad += 1
    print(f"自证：{ok} 条成立，{bad} 条失败")
    return 0 if bad == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
