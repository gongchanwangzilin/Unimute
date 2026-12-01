#!/usr/bin/env python3
"""从真实客户端 jar 生成一份「版本符号表」：某个 Minecraft 版本里有哪些类、哪些成员（名字+描述符）。

这份脚本是符号表的**唯一产出方**。产物按内容寻址：文件名带内容 sha256 的前 12 位，
文件头里再写一遍同一个指纹；消费方（Java 侧 dev.unimute.symtab）读到指纹不符必须带码拒绝。

为什么用 Python 而不是复用 HostIndexJarBuilder：这台机器不许编译（16 GB，一次 gradle 会让
所有人的构建一起 native OOM），而符号表是纯数据产物。生成器只读 jar 的类结构（常量池 +
字段表 + 方法表），不读代码段——**不重写、也不改** preflight/host 那套生成器。

用法：
    python tools/symtab/gen_symtab.py --spec tools/symtab/specs/1.20.1.json --out src/main/resources/symtab
    python tools/symtab/gen_symtab.py --self-check-remap tools/symtab/specs/1.20.1-remap-check.json

产物（写入 --out）：
    <version>--<sha12>.symtab.gz          规范文本的 gzip；指纹是**解压后**字节的 sha256
    <version>--<sha12>.provenance.json    来源文件/生成时间/重映射统计/条数

规范文本（未压缩，行尾 \\n，UTF-8）：
    unimute-symtab/1
    version=<不透明版本标识>
    namespace=<这张表的命名空间>
    classes=<n>
    members=<n>
    C<TAB><owner>
    M<TAB><owner><TAB><name><TAB><descriptor>
    F<TAB><owner><TAB><name><TAB><descriptor>

排序是规范的一部分：类按内部名升序，成员按 (owner, M/F, name, descriptor) 升序。

成员改名为什么要沿继承链传播：Fabric 的 official→intermediary 表把名字登记在**声明它的那个类型**上
（实测 `class_1000.a()Lclass_1921;` 在表里没有行，名字 `method_23193` 登记在它的接口 `class_4606` 上）。
只按「自己这个类有没有行」查，子类的覆写就会留成混淆名 `a`，而运行期它叫 `method_23193`——
这种表看起来完全正常，跨版本比对时却会把每个覆写都算成「新增」。所以这里按 tiny-remapper 的做法
沿 super/接口双向传播，并把「显式登记 / 传播得到 / 留原名」三个数分开报。
"""

from __future__ import annotations

import argparse
import gzip
import hashlib
import io
import json
import re
import struct
import sys
import zipfile
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path

FORMAT = "unimute-symtab/1"
GENERATOR = "tools/symtab/gen_symtab.py"

# 作用域：只收 Minecraft 自己的类。库提供的类型（brigadier、joml、guava……）不在客户端 jar 里，
# 若把它们也算进来，"26.3 新增了 com/mojang/math" 这种假结论就会冒出来——那只是库换了位置。
SCOPE_PREFIXES = ("net/minecraft/",)

DESCRIPTOR_CLASS_REF = re.compile(r"L([^;]+);")

MAX_PROPAGATION_ROUNDS = 64

# 类文件访问位（JVM 规范 Table 4.6-A）
ACC_PRIVATE = 0x0002
ACC_STATIC = 0x0008


class SymtabError(RuntimeError):
    """生成期的硬失败。不跳过、不降级：静默少算比失败更贵。"""


# ── class file 读取 ─────────────────────────────────────────────────────────────


@dataclass
class ClassSymbols:
    name: str
    super_name: str | None
    interfaces: tuple
    methods: set = field(default_factory=set)   # (name, descriptor)
    fields: set = field(default_factory=set)
    method_access: dict = field(default_factory=dict)  # (name, descriptor) → access
    field_access: dict = field(default_factory=dict)


_CONSTANT_SIZES = {
    3: 4, 4: 4, 9: 4, 10: 4, 11: 4, 12: 4, 17: 4, 18: 4,
    7: 2, 8: 2, 16: 2, 19: 2, 20: 2,
    15: 3,
    5: 8, 6: 8,
}


def _read_constant_pool(data: bytes, pos: int) -> tuple:
    """返回 (常量池, 新位置)。常量池下标从 1 开始，长整型/双精度占两个槽。"""
    (count,) = struct.unpack_from(">H", data, pos)
    pos += 2
    pool: list = [None] * count
    index = 1
    while index < count:
        tag = data[pos]
        pos += 1
        if tag == 1:
            (length,) = struct.unpack_from(">H", data, pos)
            pos += 2
            pool[index] = data[pos:pos + length].decode("utf-8", "replace")
            pos += length
        elif tag == 7:
            # Class 条目存的是「名字 Utf8 的下标」，不是名字本身：那个 Utf8 可能在池里更靠后，
            # 所以这里只记下标，取用时再解一层。
            (name_index,) = struct.unpack_from(">H", data, pos)
            pool[index] = ("class", name_index)
            pos += 2
        elif tag in (5, 6):
            pos += _CONSTANT_SIZES[tag]
            index += 1
        else:
            size = _CONSTANT_SIZES.get(tag)
            if size is None:
                raise SymtabError(f"未知常量池 tag={tag}（偏移 {pos - 1}）")
            pos += size
        index += 1
    return pool, pos


def _class_name(pool: list, index: int) -> str:
    entry = pool[index]
    if isinstance(entry, tuple) and entry and entry[0] == "class":
        entry = pool[entry[1]]
    if not isinstance(entry, str):
        raise SymtabError(f"常量池 #{index} 不是类名（{entry!r}）")
    return entry


def _skip_attributes(data: bytes, pos: int, count: int) -> int:
    for _ in range(count):
        pos += 2
        (length,) = struct.unpack_from(">I", data, pos)
        pos += 4 + length
    return pos


def read_class(data: bytes) -> ClassSymbols:
    if data[:4] != b"\xca\xfe\xba\xbe":
        raise SymtabError("不是 class 文件（magic 不是 CAFEBABE）")
    pool, pos = _read_constant_pool(data, 8)
    pos += 2  # access_flags
    (this_class,) = struct.unpack_from(">H", data, pos)
    (super_class,) = struct.unpack_from(">H", data, pos + 2)
    pos += 4
    (interface_count,) = struct.unpack_from(">H", data, pos)
    pos += 2
    interfaces = tuple(
        _class_name(pool, struct.unpack_from(">H", data, pos + 2 * i)[0]) for i in range(interface_count))
    pos += 2 * interface_count

    symbols = ClassSymbols(
        _class_name(pool, this_class),
        None if super_class == 0 else _class_name(pool, super_class),
        interfaces,
    )
    for target, access_map in ((symbols.fields, symbols.field_access), (symbols.methods, symbols.method_access)):
        (member_count,) = struct.unpack_from(">H", data, pos)
        pos += 2
        for _ in range(member_count):
            access, name_index, desc_index, attr_count = struct.unpack_from(">HHHH", data, pos)
            pos += 8
            member = (pool[name_index], pool[desc_index])
            target.add(member)
            access_map[member] = access
            pos = _skip_attributes(data, pos, attr_count)
    return symbols


def read_jar_classes(path: Path) -> dict:
    """整只 jar → {源内部名: ClassSymbols}。任何一个类读不出来就中止整次生成。"""
    classes: dict = {}
    with zipfile.ZipFile(path) as archive:
        for entry in archive.namelist():
            if not entry.endswith(".class") or entry.startswith("META-INF/"):
                continue
            try:
                symbols = read_class(archive.read(entry))
            except SymtabError as error:
                raise SymtabError(f"{path.name}!/{entry}: {error}") from error
            if symbols.name in classes:
                raise SymtabError(f"{path.name} 里有两个条目投影成同一个类名 {symbols.name}")
            classes[symbols.name] = symbols
    return classes


# ── 映射表（tiny v1 / v2）──────────────────────────────────────────────────────


@dataclass
class Mapping:
    classes: dict            # 源内部名 → 目标内部名
    fields: dict             # (owner, name, desc) → 目标名
    methods: dict            # (owner, name, desc) → 目标名
    namespace_from: str
    namespace_to: str
    rows: int = 0


def load_tiny(raw: bytes) -> Mapping:
    lines = raw.decode("utf-8", "replace").splitlines()
    if not lines:
        raise SymtabError("映射表是空的")
    head = lines[0].split()
    if head[0] == "tiny" and head[1] == "2":
        return _load_tiny_v2(head, lines[1:])
    if head[0] == "v1":
        return _load_tiny_v1(head, lines[1:])
    raise SymtabError(f"认不出的映射表头：{lines[0][:40]!r}")


def _load_tiny_v2(head: list, rows: list) -> Mapping:
    namespaces = head[3:]
    if len(namespaces) < 2:
        raise SymtabError(f"tiny v2 需要两个命名空间，读到 {namespaces}")
    mapping = Mapping({}, {}, {}, namespaces[0], namespaces[1])
    owner = None
    for line in rows:
        if not line:
            continue
        parts = line.split("\t")
        if parts[0] == "c":
            owner = parts[1]
            mapping.classes[owner] = parts[2]
            mapping.rows += 1
        elif parts[0] == "":
            kind, desc, first, second = parts[1], parts[2], parts[3], parts[4]
            if owner is None:
                raise SymtabError("tiny v2 的成员行出现在任何类行之前")
            if kind == "m":
                mapping.methods[(owner, first, desc)] = second
            elif kind == "f":
                mapping.fields[(owner, first, desc)] = second
            else:
                raise SymtabError(f"tiny v2 成员种类只认 m|f，读到 {kind!r}")
            mapping.rows += 1
    return mapping


def _load_tiny_v1(head: list, rows: list) -> Mapping:
    if len(head) < 3:
        raise SymtabError(f"tiny v1 需要两个命名空间，读到 {head}")
    mapping = Mapping({}, {}, {}, head[1], head[2])
    for line in rows:
        if not line:
            continue
        parts = line.split()
        kind = parts[0]
        if kind == "CLASS":
            mapping.classes[parts[1]] = parts[2]
        elif kind == "FIELD":
            mapping.fields[(parts[1], parts[3], parts[2])] = parts[4]
        elif kind == "METHOD":
            mapping.methods[(parts[1], parts[3], parts[2])] = parts[4]
        else:
            raise SymtabError(f"tiny v1 行类型只认 CLASS|FIELD|METHOD，读到 {kind!r}")
        mapping.rows += 1
    return mapping


def load_mapping(path: Path) -> Mapping:
    with zipfile.ZipFile(path) as archive:
        tiny_entries = [n for n in archive.namelist() if n.endswith(".tiny")]
        if len(tiny_entries) != 1:
            raise SymtabError(f"{path.name} 里应当恰好一份 .tiny，读到 {tiny_entries}")
        return load_tiny(archive.read(tiny_entries[0]))


def remap_descriptor(descriptor: str, classes: dict) -> str:
    def replace(match: re.Match) -> str:
        return "L" + classes.get(match.group(1), match.group(1)) + ";"

    return DESCRIPTOR_CLASS_REF.sub(replace, descriptor)


# ── 成员改名（含沿继承链传播）──────────────────────────────────────────────────


@dataclass
class MemberNaming:
    """一个类里每个成员的最终名字、这个名字是怎么来的，以及同一成员的其他登记名。"""
    names: dict = field(default_factory=dict)     # (kind, name, desc) → 目标名
    origin: dict = field(default_factory=dict)    # (kind, name, desc) → explicit|propagated|identity
    aliases: dict = field(default_factory=dict)   # (kind, name, desc) → 其他登记名（有序元组）

    def counts(self) -> dict:
        result = {"explicit": 0, "propagated": 0, "identity": 0, "aliased": 0}
        for value in self.origin.values():
            result[value] += 1
        result["aliased"] = sum(len(value) for value in self.aliases.values())
        return result


def name_members(classes: dict, mapping: Mapping | None) -> tuple:
    """算出每个类每个成员的目标名。返回 ({类名: MemberNaming}, 统计)。

    传播规则：成员名登记在**声明它的那个类型**上，覆写沿继承链继承它。所以只**向上**传播——
    从这个类自己的祖先里，按由近到远的顺序找第一个带登记名的祖先。只向下传播会出事：
    实测 `class_7454`（`fyh`）自己有一个 `search(String)List`，而某个子类里有同名同描述符的另一个成员
    被登记成 `method_4810`；向下传播会把这两个不同的成员并成一个名字，正好制造一条假改名。
    """
    naming = {name: MemberNaming() for name in classes}
    nodes = []
    for name, symbols in classes.items():
        for kind, members in (("M", symbols.methods), ("F", symbols.fields)):
            for member_name, descriptor in members:
                nodes.append((name, kind, member_name, descriptor))

    if mapping is None:
        for name, symbols in classes.items():
            for kind, members in (("M", symbols.methods), ("F", symbols.fields)):
                for member_name, descriptor in members:
                    key = (kind, member_name, descriptor)
                    naming[name].names[key] = member_name
                    naming[name].origin[key] = "identity"
        return naming, {"explicit": len(nodes), "propagated": 0, "identity": 0, "aliased": 0,
                        "conflicts": 0, "collisions": 0, "unrepresentable": 0}

    explicit: dict = {}
    for name, symbols in classes.items():
        for kind, members, source in (("M", symbols.methods, mapping.methods), ("F", symbols.fields, mapping.fields)):
            for member_name, descriptor in members:
                mapped = source.get((name, member_name, descriptor))
                if mapped is None:
                    continue
                key = (kind, member_name, descriptor)
                explicit[(name,) + key] = mapped
                naming[name].names[key] = mapped
                naming[name].origin[key] = "explicit"

    ancestors = _ancestors_nearest_first(classes)
    conflicts = 0
    for name, kind, member_name, descriptor in nodes:
        key = (kind, member_name, descriptor)
        if key in naming[name].names:
            continue
        if not _overridable(classes[name], kind, member_name, descriptor):
            naming[name].names[key] = member_name
            naming[name].origin[key] = "identity"
            continue
        found = []
        for ancestor in ancestors[name]:
            parent = classes.get(ancestor)
            if parent is None or not _overridable(parent, kind, member_name, descriptor):
                continue
            mapped = explicit.get((ancestor,) + key)
            if mapped is not None and mapped not in found:
                found.append(mapped)
        if not found:
            naming[name].names[key] = member_name
            naming[name].origin[key] = "identity"
            continue
        if len(found) > 1:
            conflicts += 1
            naming[name].aliases[key] = tuple(sorted(found[1:]))
        naming[name].names[key] = found[0]
        naming[name].origin[key] = "propagated"

    collisions, unresolved = _resolve_collisions(classes, naming)
    totals = {"explicit": 0, "propagated": 0, "identity": 0, "aliased": 0,
              "conflicts": conflicts, "collisions": collisions, "unrepresentable": unresolved}
    for entry in naming.values():
        for key, value in entry.counts().items():
            totals[key] += value
    return naming, totals


def _resolve_collisions(classes: dict, naming: dict) -> tuple:
    """一个类里不许有两个成员落到同一个「名字 + 描述符」上。

    <p>这是真实形态，不是理论问题：上游只给私有助手/合成 lambda 那条起映射名，而它的公开同描述符兄弟保持混淆名。
    传播时如果给两条都套上同一个名字，这个类在运行期会被读成「同一个成员声明了两次」——
    JVM 里那不可能，而我的表如果按集合写就会**静默少一条**（实测 1.20.1 少了 666 条）。
    处理办法：显式登记的那条保持不动，其余退回原名；退回后仍然撞车的记 unrepresentable，单独报出来，
    不许静默丢。
    """
    collisions = 0
    unresolved = 0
    for name, symbols in classes.items():
        per_class = naming[name]
        for kind, members in (("M", symbols.methods), ("F", symbols.fields)):
            groups: dict = {}
            for member_name, descriptor in members:
                key = (kind, member_name, descriptor)
                groups.setdefault((per_class.names[key], descriptor), []).append(key)
            for (_target, _descriptor), keys in groups.items():
                if len(keys) < 2:
                    continue
                collisions += 1
                for key in keys:
                    if per_class.origin[key] == "explicit":
                        continue
                    per_class.names[key] = key[1]
                    per_class.origin[key] = "identity"
                    per_class.aliases.pop(key, None)
                still = [key for key in keys if per_class.names[key] == _target]
                if len(still) > 1:
                    unresolved += 1
    return collisions, unresolved


def _overridable(symbols, kind: str, member_name: str, descriptor: str) -> bool:
    """这条声明能不能被覆写（也就能不能沿用祖先的名字）。

    只有**实例的、非 private 的方法**才有可能覆写/被覆写。私有的同名方法是一个**不同的成员**：
    上游会把名字登记在那条私有方法上（实测 `class_1044.e()V` 是 private → `method_22604`），
    把它沿继承链搬到子类的公开 `e()V` 上，子类就会凭空多出一个它运行期并不叫的名字——
    查那个名字会得到 PRESENT，而模组按那个名字去反射会 NoSuchMethodError。这就是「假 PRESENT」，
    比漏报更贵，因为下游会拿它当真。

    字段一律不传播：字段没有覆写这回事，子类声明同名字段是**另一个**字段。
    """
    if kind != "M" or member_name in ("<init>", "<clinit>"):
        return False
    access = symbols.method_access.get((member_name, descriptor))
    if access is None:
        return False
    return (access & (ACC_PRIVATE | ACC_STATIC)) == 0


def _ancestors_nearest_first(classes: dict) -> dict:
    """每个类的祖先，按**由近到远**（广度优先）排列；成环就抛，那说明类文件本身坏了。"""
    result: dict = {}
    for name, symbols in classes.items():
        order = []
        seen = set()
        queue = [symbols.super_name] if symbols.super_name else []
        queue.extend(symbols.interfaces)
        while queue:
            current = queue.pop(0)
            if current in seen:
                continue
            seen.add(current)
            order.append(current)
            parent = classes.get(current)
            if parent is None:
                continue
            if parent.super_name:
                queue.append(parent.super_name)
            queue.extend(parent.interfaces)
        if name in seen:
            raise SymtabError(f"继承关系成环：{name} 是自己的祖先——类文件坏了")
        result[name] = order
    return result


# ── 建表 ───────────────────────────────────────────────────────────────────────


@dataclass
class Table:
    version: str
    namespace: str
    classes: dict          # 目标内部名 → (methods, fields, aliases)
    source: dict
    naming: dict
    class_stats: dict
    scanned_classes: int
    excluded_out_of_scope: int


def build_table(spec: dict) -> Table:
    for key in ("version", "namespace", "source"):
        if key not in spec:
            raise SymtabError(f"spec 缺键 {key}")
    source = Path(spec["source"]["path"])
    if not source.is_file():
        raise SymtabError(f"源 jar 不存在：{source}")

    remap_spec = spec.get("remap", {"kind": "identity"})
    mapping = None
    if remap_spec["kind"] == "tiny":
        mapping = load_mapping(Path(remap_spec["table"]["path"]))
        if mapping.namespace_to != spec["namespace"]:
            raise SymtabError(
                f"映射表的目标命名空间是 {mapping.namespace_to}，spec 声明的是 {spec['namespace']}")
    elif remap_spec["kind"] != "identity":
        raise SymtabError(f"remap.kind 只认 identity|tiny，读到 {remap_spec['kind']!r}")

    raw = read_jar_classes(source)
    naming, naming_stats = name_members(raw, mapping)

    class_names = {name: (name if mapping is None else mapping.classes.get(name, name)) for name in raw}

    class_stats = {"mapped": 0, "identity": 0, "absent": 0}
    for name in raw:
        target = class_names[name]
        if mapping is None:
            class_stats["identity"] += 1
        elif target == name:
            class_stats["identity" if name in mapping.classes else "absent"] += 1
        else:
            class_stats["mapped"] += 1

    classes: dict = {}
    excluded = 0
    for name, symbols in raw.items():
        target = class_names[name]
        if not target.startswith(SCOPE_PREFIXES):
            excluded += 1
            continue
        per_class = naming[name]
        methods = set()
        fields = set()
        aliases = set()
        for kind, members, bucket in (("M", symbols.methods, methods), ("F", symbols.fields, fields)):
            for member_name, descriptor in members:
                key = (kind, member_name, descriptor)
                bucket.add((per_class.names[key], remap_descriptor(descriptor, class_names)))
                for other in per_class.aliases.get(key, ()):
                    aliases.add((kind, other, remap_descriptor(descriptor, class_names)))
        if target in classes:
            raise SymtabError(f"两个类投影成了同一个名字 {target}：同名即冲突，不许先到者胜")
        classes[target] = (methods, fields, aliases)

    _require_sum("类", class_stats, len(raw))
    _require_sum("成员", naming_stats, sum(len(s.methods) + len(s.fields) for s in raw.values()))
    return Table(spec["version"], spec["namespace"], classes, spec["source"], naming_stats,
                 class_stats, len(raw), excluded)


def _require_sum(label: str, stats: dict, total: int) -> None:
    counted = sum(value for key, value in stats.items()
                  if key not in ("conflicts", "aliased", "collisions", "unrepresentable"))
    if counted != total:
        raise SymtabError(f"{label}统计三桶相加 {counted} ≠ 总数 {total}：有成员没被算进任何一桶")


# ── 规范文本 ───────────────────────────────────────────────────────────────────


def canonical_payload(table: Table) -> bytes:
    class_rows = []
    member_rows = []
    alias_rows = []
    for name in sorted(table.classes):
        methods, fields, aliases = table.classes[name]
        class_rows.append(f"C\t{name}")
        for member_name, descriptor in methods:
            member_rows.append((name, "M", member_name, descriptor))
        for member_name, descriptor in fields:
            member_rows.append((name, "F", member_name, descriptor))
        for kind, alias, descriptor in aliases:
            alias_rows.append((name, kind, alias, descriptor))
    member_rows.sort()
    alias_rows.sort()

    header = [
        FORMAT,
        f"version={table.version}",
        f"namespace={table.namespace}",
        f"classes={len(class_rows)}",
        f"members={len(member_rows)}",
        f"aliases={len(alias_rows)}",
    ]
    body = class_rows + [f"{kind}\t{owner}\t{name}\t{desc}" for owner, kind, name, desc in member_rows]
    body += [f"A\t{kind}\t{owner}\t{name}\t{desc}" for owner, kind, name, desc in alias_rows]
    return ("\n".join(header + body) + "\n").encode("utf-8")


def parse_payload(raw: bytes) -> Table:
    """自检用：把规范文本读回数据结构，确保写出去的东西读得回来。"""
    lines = raw.decode("utf-8").split("\n")
    if lines[0] != FORMAT:
        raise SymtabError(f"表头不是 {FORMAT}：{lines[0]!r}")
    head = dict(line.split("=", 1) for line in lines[1:6])
    classes: dict = {}
    members = 0
    aliases = 0
    for line in lines[6:]:
        if not line:
            continue
        parts = line.split("\t")
        if parts[0] == "C":
            classes[parts[1]] = (set(), set(), set())
        elif parts[0] in ("M", "F"):
            slot = 0 if parts[0] == "M" else 1
            if parts[1] not in classes:
                raise SymtabError(f"成员行出现在它自己的类行之前：{parts[1]}")
            classes[parts[1]][slot].add((parts[2], parts[3]))
            members += 1
        elif parts[0] == "A":
            if parts[2] not in classes:
                raise SymtabError(f"别名行出现在它自己的类行之前：{parts[2]}")
            classes[parts[2]][2].add((parts[1], parts[3], parts[4]))
            aliases += 1
        else:
            raise SymtabError(f"不认得的行类型 {parts[0]!r}")
    if int(head["classes"]) != len(classes):
        raise SymtabError(f"头里写 classes={head['classes']}，正文是 {len(classes)}")
    if int(head["members"]) != members:
        raise SymtabError(f"头里写 members={head['members']}，正文是 {members}")
    if int(head["aliases"]) != aliases:
        raise SymtabError(f"头里写 aliases={head['aliases']}，正文是 {aliases}")
    return Table(head["version"], head["namespace"], classes, {}, {}, {}, 0, 0)


# ── 产物 ───────────────────────────────────────────────────────────────────────


def sha256_bytes(raw: bytes) -> str:
    return hashlib.sha256(raw).hexdigest()


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def gzip_deterministic(raw: bytes) -> bytes:
    buffer = io.BytesIO()
    with gzip.GzipFile(fileobj=buffer, mode="wb", compresslevel=9, mtime=0) as handle:
        handle.write(raw)
    return buffer.getvalue()


def write_table(table: Table, out_dir: Path, mapping_path: str | None, spec_path: Path) -> dict:
    payload = canonical_payload(table)
    content_sha = sha256_bytes(payload)
    parse_payload(payload)  # 写出去的东西必须读得回来，读不回来就不许落盘

    out_dir.mkdir(parents=True, exist_ok=True)
    stem = f"{table.version}--{content_sha[:12]}"
    table_path = out_dir / f"{stem}.symtab.gz"
    table_path.write_bytes(gzip_deterministic(payload))

    methods = sum(len(entry[0]) for entry in table.classes.values())
    fields = sum(len(entry[1]) for entry in table.classes.values())
    provenance = {
        "format": FORMAT,
        "version": table.version,
        "namespace": table.namespace,
        "contentSha256": content_sha,
        "file": table_path.name,
        "generatedAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "generator": {
            "name": GENERATOR,
            "sha256": sha256_file(Path(__file__)),
            "sha256Means": "生成器在**生成这一刻**的内容指纹。与仓库里后来改过的版本不一致是正常的，"
                           "它说明这张表不是从当前那份生成器产出的——这正是要记它的理由。",
        },
        "spec": {
            "path": str(spec_path),
            "sha256": sha256_file(spec_path),
            "content": json.loads(spec_path.read_text(encoding="utf-8")),
            "means": "这份表用的参数集（源 jar、映射表、命名空间、谱系标识）原样抄下来，"
                     "这样只凭 provenance + 仓库里的生成器就能重跑，不用去猜当时用了哪份 spec。",
        },
        "sources": {
            "jar": table.source["path"],
            "jarSha256": sha256_file(Path(table.source["path"])),
            "jarBytes": Path(table.source["path"]).stat().st_size,
            "note": table.source.get("note", ""),
            "mapping": mapping_path,
            "mappingSha256": None if mapping_path is None else sha256_file(Path(mapping_path)),
            "mappingNamespace": None if mapping_path is None else f"{table.namespace}（由映射表给出）",
        },
        "scope": {
            "prefixes": list(SCOPE_PREFIXES),
            "scannedClasses": table.scanned_classes,
            "keptClasses": len(table.classes),
            "excludedOutsideScope": table.excluded_out_of_scope,
            "scannedMembers": sum(value for key, value in table.naming.items()
                                  if key not in ("conflicts", "aliased", "collisions", "unrepresentable")),
            "keptMembersNote": "上面 counts.members 只数作用域内的类；scannedMembers 是整只 jar 的成员数，"
                               "两者之差就是 excludedOutsideScope 那些类自己的成员。两个数都写出来，"
                               "是为了让「表里怎么比 jar 少了」能被自己解释，而不是要读者去猜。",
            "excludedMeans": (
                "客户端 jar 里不属于 net/minecraft/ 的类（加载器、语言适配层等）。"
                "库提供的类型（brigadier/joml/guava）本来就不在 jar 里，不在统计内。"
            ),
        },
        "classNames": table.class_stats,
        "memberNames": table.naming,
        "counts": {
            "classes": len(table.classes),
            "members": methods + fields,
            "methods": methods,
            "fields": fields,
            "aliases": sum(len(entry[2]) for entry in table.classes.values()),
            "aliasMeans": (
                "上游映射表在同一个成员上登记了两个名字（记录组件 comp_NNNN 与方法名 method_NNNN，"
                "或多条接口各登记一个）。表里保留主名，另一个名字记为别名：查任何一个名字都算「有这个成员」，"
                "跨版本比对也按「主名或别名命中」算既有，两种登记都不会被读成缺席。"
            ),
        },
    }
    provenance_path = out_dir / f"{stem}.provenance.json"
    provenance_path.write_text(json.dumps(provenance, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return {"table": table_path, "provenance": provenance_path, "sha256": content_sha}


# ── 自检：把重映射器与一份已知正确的对照产物逐成员比 ────────────────────────────


def self_check_remap(spec: dict) -> int:
    """用真实映射表重映射一个混淆 jar，与一份已知正确的对照产物比**覆盖率**。

    为什么比覆盖而不比逐字节相等：上游映射表会在同一个成员上登记两个名字（记录组件的 `comp_NNNN`
    与方法名 `method_NNNN`、或多条接口各登记一个），挑哪一个都是「表里登记过的名字」，而我挑的那个
    不必与另一条流水线挑的一致。真正会伤下游的是**缺席**——对照产物里有、我这里没有的名字，
    会让下游把存在的符号读成不存在。所以判据是：对照产物的每一个类、每一个成员，在我这里
    必须能按「主名」或「别名」命中。
    """
    mapping = load_mapping(Path(spec["remap"]["table"]["path"]))
    raw = read_jar_classes(Path(spec["source"]["path"]))
    naming, _stats = name_members(raw, mapping)
    ours = {}
    for name, symbols in raw.items():
        target = mapping.classes.get(name, name)
        per_class = naming[name]
        methods = set()
        fields = set()
        for kind, members, bucket in (("M", symbols.methods, methods), ("F", symbols.fields, fields)):
            for member_name, descriptor in members:
                key = (kind, member_name, descriptor)
                mapped = remap_descriptor(descriptor, mapping.classes)
                bucket.add((per_class.names[key], mapped))
                for other in per_class.aliases.get(key, ()):
                    bucket.add((other, mapped))
        ours[target] = (methods, fields)

    reference = {}
    for name, symbols in read_jar_classes(Path(spec["reference"]["path"])).items():
        reference[name] = (set(symbols.methods), set(symbols.fields))

    shared = sorted(set(ours) & set(reference))
    only_reference = sorted(set(reference) - set(ours))
    missing = {}
    for name in shared:
        holes = (reference[name][0] - ours[name][0]) | (reference[name][1] - ours[name][1])
        if holes:
            missing[name] = sorted(holes)

    reference_cells = sum(len(cells[0]) + len(cells[1]) for cells in reference.values())
    missing_cells = sum(len(holes) for holes in missing.values())
    print(f"self-check: ours={len(ours)} reference={len(reference)} shared={len(shared)}")
    print(f"  reference classes missing from ours: {len(only_reference)}")
    print(f"  reference member cells: {reference_cells}, missing from ours: {missing_cells} "
          f"({missing_cells / reference_cells:.4%})")
    for name in only_reference[:10]:
        print(f"    class missing: {name}")
    for name in list(missing)[:10]:
        print(f"    member missing: {name} {missing[name][:2]}")
    ok = not only_reference and not missing
    print("self-check:", "PASS" if ok else "FAIL")
    return 0 if ok else 1


def main(argv: list) -> int:
    parser = argparse.ArgumentParser(description="生成/自检版本符号表")
    parser.add_argument("--spec", help="版本 spec json")
    parser.add_argument("--out", help="产物目录")
    parser.add_argument("--self-check-remap", dest="self_check", help="重映射自检 spec json")
    args = parser.parse_args(argv)

    if args.self_check:
        return self_check_remap(json.loads(Path(args.self_check).read_text(encoding="utf-8")))
    if not args.spec or not args.out:
        parser.error("需要 --spec 与 --out")
    spec = json.loads(Path(args.spec).read_text(encoding="utf-8"))
    table = build_table(spec)
    written = write_table(table, Path(args.out), spec.get("remap", {}).get("table", {}).get("path"),
                          Path(args.spec))
    print(f"wrote {written['table']} sha256={written['sha256']}")
    print(f"  classes={len(table.classes)} scanned={table.scanned_classes} "
          f"excluded={table.excluded_out_of_scope} namespace={table.namespace}")
    print(f"  classNames={table.class_stats} memberNames={table.naming}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
