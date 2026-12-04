#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""最小 class 文件读取器：只读得到「声明」，不改、不写。

为什么要自己读，而不是用产品里那份解析：
装载完整性的判据是 `declared == carried + refused`，如果 declared 也由被审计的
那份代码算出来，等式两边就是一个来源，永远成立，也永远证明不了「没少东西」。
所以这一份独立解析只回答一个问题——**制品自己的字节里写了哪些声明**，
连行号都不猜；判不出来的形态返回 None，由上层记「未验证」。

覆盖的属性：class / field / method 的 RuntimeVisibleAnnotations 与
RuntimeInvisibleAnnotations（Mixin 注解都是 CLASS 保留，落在不可见那一侧），
以及 Code 属性里的字节码（用于数调用点）。其余属性按长度跳过。
"""

import struct

# --- 常量池标签 ---------------------------------------------------------------
_UTF8 = 1
_INT = 3
_FLOAT = 4
_LONG = 5
_DOUBLE = 6
_CLASS = 7
_STRING = 8
_FIELDREF = 9
_METHODREF = 10
_IMETHODREF = 11
_NAMEANDTYPE = 12
_METHODHANDLE = 15
_METHODTYPE = 16
_DYNAMIC = 17
_INVOKEDYNAMIC = 18
_MODULE = 19
_PACKAGE = 20


class ClassFormat(Exception):
    """字节不是我们能读的 class 文件：上层记「未验证」，不许当成「没有声明」。"""


class Ref(object):
    """一个被引用的成员：owner / name / descriptor / 是不是接口方法。"""

    __slots__ = ("owner", "name", "desc", "opcode", "ordinal", "in_method", "method_desc")

    def __init__(self, owner, name, desc, opcode, ordinal, in_method, method_desc):
        self.owner = owner
        self.name = name
        self.desc = desc
        self.opcode = opcode
        self.ordinal = ordinal
        self.in_method = in_method
        self.method_desc = method_desc

    def key(self):
        return "%s#%s%s" % (self.owner, self.name, self.desc)


class Annotation(object):
    __slots__ = ("desc", "values", "target")

    def __init__(self, desc, values, target):
        self.desc = desc
        self.values = values
        self.target = target  # "class" / "field:<name>" / "method:<name><desc>"

    def simple(self):
        d = self.desc
        if d.startswith("L") and d.endswith(";"):
            d = d[1:-1]
        return d.rsplit("/", 1)[-1].replace("$", ".")


class ClassFile(object):
    def __init__(self):
        self.major = 0
        self.access = 0
        self.name = ""
        self.super_name = None
        self.interfaces = []
        self.fields = []  # list of dict(access, name, desc, annotations)
        self.methods = []  # list of dict(access, name, desc, annotations, code)
        self.annotations = []  # class-level
        self.refs = []  # list of Ref
        self.utf8 = {}
        # 常量池里的整数（`_INT`）。注解的整型值是 `{"const": idx}`，不把它解开，
        # 「这条注入的 require 是几」就永远答不出来——而 `require=0` 正是「模组自己说可以没有」。
        self.ints = {}

    # -- helpers --------------------------------------------------------------
    def int_value(self, value):
        """注解里一个整型值：`{"const": idx}` 指向常量池 Integer；解不出返回 None。

        **解不出与「值是 0」必须分开**：前者是「我们没取到」，后者是上游默认值 0（fail soft）。
        把前者当成 0，等于替模组声明了一条它没写的宽容。
        """
        if isinstance(value, dict) and "const" in value:
            return self.ints.get(value["const"])
        return None

    def has_annotation(self, simple):
        return any(a.simple() == simple for a in self.annotations)

    def annotation(self, simple):
        for a in self.annotations:
            if a.simple() == simple:
                return a
        return None


def _u1(b, i):
    return b[i], i + 1


def _u2(b, i):
    return struct.unpack_from(">H", b, i)[0], i + 2


def _u4(b, i):
    return struct.unpack_from(">I", b, i)[0], i + 4


def parse(data):
    cf = ClassFile()
    if len(data) < 10 or data[0:4] != b"\xca\xfe\xba\xbe":
        raise ClassFormat("not a class file")
    _, cf.major = struct.unpack_from(">HH", data, 4)
    count, i = _u2(data, 8)
    cp = [None] * count
    k = 1
    while k < count:
        tag = data[i]
        i += 1
        if tag == _UTF8:
            n, i = _u2(data, i)
            try:
                text = data[i:i + n].decode("utf-8", "replace")
            except Exception:
                text = ""
            cp[k] = (_UTF8, text)
            i += n
        elif tag in (_INT, _FLOAT):
            cp[k] = (tag, data[i:i + 4])
            i += 4
        elif tag in (_LONG, _DOUBLE):
            cp[k] = (tag, data[i:i + 8])
            i += 8
            k += 1
        elif tag in (_CLASS, _STRING, _METHODTYPE, _MODULE, _PACKAGE):
            idx, i = _u2(data, i)
            cp[k] = (tag, idx)
        elif tag in (_FIELDREF, _METHODREF, _IMETHODREF, _NAMEANDTYPE, _DYNAMIC, _INVOKEDYNAMIC):
            a, i = _u2(data, i)
            b_, i = _u2(data, i)
            cp[k] = (tag, a, b_)
        elif tag == _METHODHANDLE:
            a = data[i]
            i += 1
            b_, i = _u2(data, i)
            cp[k] = (tag, a, b_)
        else:
            raise ClassFormat("unknown constant pool tag %d at %d" % (tag, i - 1))
        k += 1

    def utf8(idx):
        e = cp[idx] if 0 < idx < len(cp) else None
        if e and e[0] == _UTF8:
            return e[1]
        return None

    def cls(idx):
        e = cp[idx] if 0 < idx < len(cp) else None
        if e and e[0] == _CLASS:
            return utf8(e[1]) or ""
        return None

    def name_and_type(idx):
        e = cp[idx] if 0 < idx < len(cp) else None
        if e and e[0] == _NAMEANDTYPE:
            return utf8(e[1]) or "", utf8(e[2]) or ""
        return "", ""

    for k in range(1, len(cp)):
        e = cp[k]
        if e and e[0] == _UTF8:
            cf.utf8[k] = e[1]
        elif e and e[0] == _INT:
            cf.ints[k] = struct.unpack(">i", e[1])[0]

    cf.access, i = _u2(data, i)
    this_idx, i = _u2(data, i)
    super_idx, i = _u2(data, i)
    cf.name = cls(this_idx) or ""
    cf.super_name = cls(super_idx) if super_idx else None
    n_if, i = _u2(data, i)
    for _ in range(n_if):
        idx, i = _u2(data, i)
        cf.interfaces.append(cls(idx) or "")

    # --- 注解（field / method / class 共用同一段解析） ------------------------
    def read_annotations(j, target):
        num, j = _u2(data, j)
        out = []
        for _ in range(num):
            j += 2  # annotation type index（descriptor 从下面 element 之前再读）
            # 真正的 annotation type 在上面 +2 处
        return out

    def skip_element_value(j):
        tag = chr(data[j])
        j += 1
        if tag in "BCDFIJSZsc":
            j += 2
        elif tag == "e":
            j += 4
        elif tag == "@":
            j = skip_annotation(j)
        elif tag == "[":
            n, j = _u2(data, j)
            for _ in range(n):
                j = skip_element_value(j)
        else:
            raise ClassFormat("unknown element_value tag %r" % tag)
        return j

    def skip_annotation(j):
        j += 2
        n, j = _u2(data, j)
        for _ in range(n):
            j += 2
            j = skip_element_value(j)
        return j

    def read_element_value(j):
        tag = chr(data[j])
        j += 1
        if tag == "s":
            idx, j = _u2(data, j)
            return utf8(idx), j
        if tag in "BCDFIJSZ":
            idx, j = _u2(data, j)
            return {"const": idx}, j
        if tag == "c":
            idx, j = _u2(data, j)
            return {"class": utf8(idx)}, j
        if tag == "e":
            t, j = _u2(data, j)
            v, j = _u2(data, j)
            return {"enum": (utf8(t), utf8(v))}, j
        if tag == "@":
            ann, j = read_annotation(j)
            return ann, j
        if tag == "[":
            n, j = _u2(data, j)
            vals = []
            for _ in range(n):
                v, j = read_element_value(j)
                vals.append(v)
            return {"array": vals}, j
        raise ClassFormat("unknown element_value tag %r" % tag)

    def read_annotation(j, target="?"):
        type_idx, j = _u2(data, j)
        desc = utf8(type_idx) or ""
        n, j = _u2(data, j)
        values = {}
        for _ in range(n):
            name_idx, j = _u2(data, j)
            name = utf8(name_idx) or ""
            value, j = read_element_value(j)
            values[name] = value
        return Annotation(desc, values, target), j

    def read_annos_attr(j, target, out):
        num, j = _u2(data, j)
        for _ in range(num):
            ann, j = read_annotation(j, target)
            out.append(ann)
        return j

    def read_attributes(j, owner_kind, target, sink):
        """读一组属性；注解进 sink，Code 交给回调取字节码。"""
        num, j = _u2(data, j)
        code = None
        for _ in range(num):
            name_idx, j = _u2(data, j)
            name = utf8(name_idx) or ""
            length, j = _u4(data, j)
            end = j + length
            if name in ("RuntimeVisibleAnnotations", "RuntimeInvisibleAnnotations"):
                read_annos_attr(j, target, sink)
            elif name in ("RuntimeVisibleParameterAnnotations", "RuntimeInvisibleParameterAnnotations"):
                nparams = data[j]
                j += 1
                for _ in range(nparams):
                    read_annos_attr(j, target, sink)
                    num2, j2 = _u2(data, j)
                    # 上面的 read_annos_attr 已经跳过，这里重新走一遍以对齐
                    # （read_annos_attr 返回的 j 丢掉了，这里按同样规则重算）
                    j = j
                # 参数注解对声明面无关紧要，跳过剩余内容用 end 对齐
            elif name == "Code":
                max_stack, j2 = _u2(data, j)
                max_locals, j3 = _u2(data, j2)
                code_len, j4 = _u4(data, j3)
                code = data[j4:j4 + code_len]
            j = end
        return j, code

    # --- fields ---------------------------------------------------------------
    n_fields, i = _u2(data, i)
    for _ in range(n_fields):
        access, i = _u2(data, i)
        name_idx, i = _u2(data, i)
        desc_idx, i = _u2(data, i)
        fname = utf8(name_idx) or ""
        fdesc = utf8(desc_idx) or ""
        annos = []
        i, _code = read_attributes(i, "field", "field:" + fname, annos)
        cf.fields.append({"access": access, "name": fname, "desc": fdesc, "annotations": annos})

    # --- methods --------------------------------------------------------------
    n_methods, i = _u2(data, i)
    for _ in range(n_methods):
        access, i = _u2(data, i)
        name_idx, i = _u2(data, i)
        desc_idx, i = _u2(data, i)
        mname = utf8(name_idx) or ""
        mdesc = utf8(desc_idx) or ""
        annos = []
        target = "method:" + mname + mdesc
        i, code = read_attributes(i, "method", target, annos)
        cf.methods.append({
            "access": access, "name": mname, "desc": mdesc,
            "annotations": annos, "code": code,
        })

    # --- class attributes -----------------------------------------------------
    annos = []
    i, _unused = read_attributes(i, "class", "class", annos)
    cf.annotations = annos

    cf.refs = _scan_refs(cf, cp, utf8, cls, name_and_type)
    return cf


_CALL_OPS = {
    0xB6: "invokevirtual", 0xB7: "invokespecial", 0xB8: "invokestatic", 0xB9: "invokeinterface",
}
_FIELD_OPS = {0xB2: "getstatic", 0xB3: "putstatic", 0xB4: "getfield", 0xB5: "putfield"}
_OPERAND_LEN = {}
for _op in list(range(0x00, 0x0F)):
    _OPERAND_LEN[_op] = 0
_OPERAND_LEN.update({
    0x10: 1, 0x11: 2, 0x12: 1, 0x13: 2, 0x14: 2,
    0x15: 1, 0x16: 1, 0x17: 1, 0x18: 1, 0x19: 1,
    0x36: 1, 0x37: 1, 0x38: 1, 0x39: 1, 0x3A: 1,
    0x84: 2, 0x99: 2, 0x9A: 2, 0x9B: 2, 0x9C: 2, 0x9D: 2, 0x9E: 2, 0x9F: 2,
    0xA0: 2, 0xA1: 2, 0xA2: 2, 0xA3: 2, 0xA4: 2, 0xA5: 2, 0xA6: 2, 0xA7: 2, 0xA8: 2,
    0xA9: 1, 0xB2: 2, 0xB3: 2, 0xB4: 2, 0xB5: 2, 0xB6: 2, 0xB7: 2, 0xB8: 2,
    0xB9: 4, 0xBA: 4, 0xBB: 2, 0xBC: 1, 0xBD: 2,
    0xC0: 2, 0xC1: 2, 0xC5: 3, 0xC6: 2, 0xC7: 2,
    0xC8: 4, 0xC9: 4,
})
for _op in range(0x1A, 0x36):
    _OPERAND_LEN[_op] = 0
for _op in range(0x3B, 0x84):
    _OPERAND_LEN[_op] = 0
for _op in range(0x85, 0x99):
    _OPERAND_LEN[_op] = 0
for _op in range(0xAC, 0xB2):
    _OPERAND_LEN[_op] = 0
for _op in (0xBE, 0xBF, 0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x0E):
    _OPERAND_LEN[_op] = 0
_OPERAND_LEN[0xC4] = 1  # wide 特殊处理


def _scan_refs(cf, cp, utf8, cls, name_and_type):
    """走一遍每个方法的 Code，数「调用点」而不是「常量池里出现过」。

    差别是要紧的：同一个方法被调两次与调一次，常量池里都只有一条引用。
    声明面要的是**写了几处**，所以按指令序数记 ordinal。
    """
    out = []
    for m in cf.methods:
        code = m.get("code")
        if not code:
            continue
        pc = 0
        ordinal = 0
        n = len(code)
        while pc < n:
            op = code[pc]
            if op == 0xAA:  # tableswitch
                pc = (pc + 4) & ~3
                default_off = struct.unpack_from(">i", code, pc)[0]
                low, high = struct.unpack_from(">ii", code, pc + 4)
                pc += 12 + (high - low + 1) * 4
                _ = default_off
                continue
            if op == 0xAB:  # lookupswitch
                pc = (pc + 4) & ~3
                pc += 8
                npairs = struct.unpack_from(">i", code, pc - 4)[0]
                pc += npairs * 8
                continue
            if op == 0xC4:  # wide
                nxt = code[pc + 1]
                pc += 4 if nxt == 0x84 else 2
                continue
            if op in _CALL_OPS or op in _FIELD_OPS:
                idx = struct.unpack_from(">H", code, pc + 1)[0]
                e = cp[idx] if 0 < idx < len(cp) else None
                if e and e[0] in (_METHODREF, _IMETHODREF) and len(e) >= 3:
                    owner = cls(e[1]) or ""
                    name, desc = name_and_type(e[2])
                    out.append(Ref(owner, name, desc, _CALL_OPS.get(op, _FIELD_OPS.get(op)),
                                   ordinal, m["name"], m["desc"]))
                    ordinal += 1
                elif e and e[0] == _FIELDREF and len(e) >= 3:
                    owner = cls(e[1]) or ""
                    name, desc = name_and_type(e[2])
                    out.append(Ref(owner, name, desc, _FIELD_OPS.get(op, "field"),
                                   ordinal, m["name"], m["desc"]))
                    ordinal += 1
            pc += 1 + _OPERAND_LEN.get(op, 0)
    return out
