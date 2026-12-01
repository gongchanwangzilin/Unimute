#!/usr/bin/env python3
"""版本符号表生成器：从真实宿主字节码生成「某版本某命名空间里有哪些符号」的表。

这张表是跨版本相容性判定的**唯一**版本知识来源。判定的代码里没有 `if (version == ...)`
——加一个版本就是加一份表（`libs/version-tables/<version>-<namespace>-<sha8>.tsv` 与其
`.properties` 自述），消费方按版本号与命名空间取表，取不到就带码拒绝。

三条口径（与项目既有规矩一致）：

1. **只记录字节码事实**：类的 super／interfaces／access 与声明的方法、字段全部来自 class 文件的
   fields_info / methods_info 表，不推断继承来的成员（查继承是消费方的事），不猜。
2. **同名是 identity，不是 absent**（CREW.md §7）：映射表里没有这一行的成员保留原名的写法，
   这类成员照样进表；把它们当成「映射不上所以不写」正是那次 68359→68666 的缺口。
3. **自述里不许出现绝对路径**（`ProvenancePaths` 的规矩）：产物按内容寻址，写源文件名与 sha256。

表的形状（TSV，第一行是注释头）：

    # version-table v1
    CLASS    <owner>  -          -                 <super>  <interfaces,>  <access>  <coverage>
    METHOD   <owner>  <name>     <descriptor>      -        -              <access>  <coverage>
    FIELD    <owner>  <name>     <descriptor>      -        -              <access>  <coverage>

`coverage` 两档：`full` = 这个类的成员表也完整；`names-only` = 只保证类名完整（库 jar 用这一档，
成员查询会得到「未核」而不是「不存在」）。命名空间前缀的覆盖范围写在自述的 `coverage.full` /
`coverage.names-only` 里。

用法：

    python3 tools/version-table/gen.py \\
        --version 1.20.1 --namespace intermediary \\
        --jar libs/minecraft-1.20.1-intermediary.jar \\
        --version-json D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.json \\
        --libraries-root D:/Minecraft/meta/libraries \\
        --out-dir libs/version-tables

    # 混淆版本：先按映射把名字换成目标命名空间
    python3 tools/version-table/gen.py --version 1.21.1 --namespace intermediary \\
        --jar <client jar> --map-from official --tiny <intermediary-1.21.1.jar 内的 mappings.tiny> ...

    # 由已有表换命名空间（mojmap ↔ intermediary），不重读字节码
    python3 tools/version-table/gen.py --version 1.20.1 --namespace mojmap \\
        --rename libs/version-tables/1.20.1-intermediary-<sha8>.tsv \\
        --tiny libs/maps/mojmap-intermediary-a577a487.tiny ...
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import struct
import sys
import zipfile

TABLE_HEADER = "# version-table v1"
COLUMNS = ["kind", "owner", "member", "descriptor", "super", "interfaces", "access", "coverage"]
DESC_CLASS = re.compile(r"L([^;<>]+);")


# ---------------------------------------------------------------- class files


class ClassFileError(Exception):
    """一个 class 文件读不动：整次生成中止，绝不跳过。跳过的后果是「宿主没有这个成员」。"""


def read_class(data: bytes) -> dict:
    """只读声明面：this/super/interfaces/fields/methods 的 access 与 name+descriptor。"""
    if len(data) < 10 or data[:4] != bytes([0xCA, 0xFE, 0xBA, 0xBE]):
        raise ClassFileError("不是 class 文件（magic 不符）")
    pos = 8
    (cp_count,) = struct.unpack_from(">H", data, pos)
    pos += 2
    pool = [None] * cp_count
    i = 1
    while i < cp_count:
        tag = data[pos]
        pos += 1
        if tag == 1:  # Utf8
            (ln,) = struct.unpack_from(">H", data, pos)
            pos += 2
            pool[i] = mutf8(data[pos:pos + ln], pos)
            pos += ln
        elif tag in (7, 8, 16, 19, 20):  # Class, String, MethodType, Module, Package
            pool[i] = ("ref", struct.unpack_from(">H", data, pos)[0])
            pos += 2
        elif tag == 15:  # MethodHandle
            pos += 3
        elif tag in (3, 4, 9, 10, 11, 12, 17, 18):
            pos += 4
        elif tag in (5, 6):  # Long, Double 占两个槽
            pos += 8
            i += 1
        else:
            raise ClassFileError("常量池 tag %d 不认识（off=%d）" % (tag, pos - 1))
        i += 1
    access, this_idx, super_idx = struct.unpack_from(">HHH", data, pos)
    pos += 6
    (iface_count,) = struct.unpack_from(">H", data, pos)
    pos += 2
    interfaces = []
    for _ in range(iface_count):
        (idx,) = struct.unpack_from(">H", data, pos)
        pos += 2
        interfaces.append(pool_name(pool, idx))
    fields, methods = [], []
    for kind in ("field", "method"):
        (count,) = struct.unpack_from(">H", data, pos)
        pos += 2
        target = fields if kind == "field" else methods
        for _ in range(count):
            m_access, name_idx, desc_idx, attr_count = struct.unpack_from(">HHHH", data, pos)
            pos += 8
            target.append((pool[name_idx], pool[desc_idx], m_access))
            for _ in range(attr_count):
                (_n_idx, ln) = struct.unpack_from(">HI", data, pos)
                pos += 6 + ln
    return {
        "name": pool_name(pool, this_idx),
        "super": pool_name(pool, super_idx) if super_idx else None,
        "interfaces": interfaces,
        "access": access,
        "fields": fields,
        "methods": methods,
    }


def mutf8(raw: bytes, offset: int) -> str:
    """class 文件的常量池字符串是 modified UTF-8（CESU-8 风格），不是标准 UTF-8：`0xC0 0x80` 表示 NUL。"""
    out = []
    i = 0
    while i < len(raw):
        first = raw[i]
        if first < 0x80:
            out.append(chr(first))
            i += 1
        elif (first & 0xE0) == 0xC0 and i + 1 < len(raw):
            out.append(chr(((first & 0x1F) << 6) | (raw[i + 1] & 0x3F)))
            i += 2
        elif (first & 0xF0) == 0xE0 and i + 2 < len(raw):
            out.append(chr(((first & 0x0F) << 12) | ((raw[i + 1] & 0x3F) << 6) | (raw[i + 2] & 0x3F)))
            i += 3
        else:
            raise ClassFileError("常量池字符串不是合法 MUTF-8（off=%d）" % (offset + i))
    return "".join(out)


def pool_name(pool, idx):
    if not idx:
        return None
    entry = pool[idx]
    if isinstance(entry, tuple) and entry[0] == "ref":
        return pool[entry[1]]
    if isinstance(entry, str):
        return entry
    raise ClassFileError("常量池槽 %d 不是 Class/Utf8（%r）" % (idx, entry))


# ---------------------------------------------------------------- mappings


def read_tiny_v2(path):
    """tiny v2：`c <from> <to>` 起类块，`<tab>m <fromdesc> <fromname> <toname>` 是成员。"""
    classmap, methodmap, fieldmap = {}, {}, {}
    current = None
    with open(path, "r", encoding="utf-8") as fh:
        head = fh.readline().rstrip("\n").split("\t")
        if head[:2] != ["tiny", "2"]:
            raise SystemExit("%s: 不是 tiny v2（头行 %r）" % (path, head))
        for line in fh:
            if not line.strip() or line.startswith("#"):
                continue
            indent = len(line) - len(line.lstrip("\t"))
            parts = line.strip("\n").split("\t")
            if indent == 0:
                if parts[0] == "c":
                    current = parts[1]
                    classmap[parts[1]] = parts[2]
            else:
                if current is None or len(parts) < 4:
                    continue
                if parts[0] == "m":
                    methodmap[(current, parts[2], parts[1])] = parts[3]
                elif parts[0] == "f":
                    fieldmap[(current, parts[2], parts[1])] = parts[3]
    return classmap, methodmap, fieldmap


def read_tiny_v1(path):
    """tiny v1：`CLASS <from> <to>` / `METHOD <owner> <fromdesc> <fromname> <toname>`。"""
    classmap, methodmap, fieldmap = {}, {}, {}
    with open(path, "r", encoding="utf-8") as fh:
        head = fh.readline().rstrip("\n").split("\t")
        if head[0] != "v1":
            raise SystemExit("%s: 不是 tiny v1（头行 %r）" % (path, head))
        for line in fh:
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 3:
                continue
            if parts[0] == "CLASS":
                classmap[parts[1]] = parts[2]
            elif parts[0] == "METHOD" and len(parts) >= 5:
                methodmap[(parts[1], parts[3], parts[2])] = parts[4]
            elif parts[0] == "FIELD" and len(parts) >= 5:
                fieldmap[(parts[1], parts[3], parts[2])] = parts[4]
    return classmap, methodmap, fieldmap


def read_tiny(path):
    with open(path, "r", encoding="utf-8") as fh:
        head = fh.readline()
    return read_tiny_v2(path) if head.startswith("tiny\t2") else read_tiny_v1(path)


def remap_desc(desc, classmap):
    return DESC_CLASS.sub(lambda m: "L" + classmap.get(m.group(1), m.group(1)) + ";", desc)


# ---------------------------------------------------------------- table rows


def scan_jar(jar_path, classmap, methodmap, fieldmap, package_of, full_prefixes):
    """读一个 jar 的全部 class 声明，按目标命名空间给出 (kind, owner, member, desc, super, ifaces, access, coverage)。"""
    rows = []
    classes = 0
    with zipfile.ZipFile(jar_path) as z:
        for entry in z.namelist():
            if not entry.endswith(".class") or entry.startswith("META-INF/"):
                continue
            facts = read_class(z.read(entry))
            owner = classmap.get(facts["name"], facts["name"])
            full = any(owner.startswith(p) for p in full_prefixes)
            coverage = "full" if full else "names-only"
            classes += 1
            super_name = facts["super"]
            super_mapped = classmap.get(super_name, super_name) if super_name else "-"
            ifaces = ",".join(sorted(classmap.get(i, i) for i in facts["interfaces"])) or "-"
            rows.append(("CLASS", owner, "-", "-", super_mapped or "-", ifaces, str(facts["access"]), coverage))
            if not full:
                continue
            for name, desc, access in facts["fields"]:
                toname = fieldmap.get((facts["name"], name, desc))
                rows.append((
                    "FIELD", owner, toname or name,
                    remap_desc(desc, classmap), "-", "-", str(access), coverage))
            for name, desc, access in facts["methods"]:
                toname = methodmap.get((facts["name"], name, desc))
                rows.append((
                    "METHOD", owner, toname or name,
                    remap_desc(desc, classmap), "-", "-", str(access), coverage))
    return rows, classes


def rename_rows(rows, classmap, methodmap, fieldmap):
    """把一张表整体换到另一个命名空间（intermediary → mojmap 这种），不重读字节码。"""
    out = []
    for (kind, owner, member, desc, sup, ifaces, access, coverage) in rows:
        new_owner = classmap.get(owner, owner)
        new_sup = classmap.get(sup, sup) if sup != "-" else "-"
        new_ifaces = ",".join(sorted(classmap.get(x, x) for x in ifaces.split(","))) if ifaces != "-" else "-"
        new_member = member
        if kind != "CLASS":
            toname = (methodmap if kind == "METHOD" else fieldmap).get((owner, member, desc))
            new_member = toname or member
        out.append((kind, new_owner, new_member, remap_desc(desc, classmap) if desc != "-" else "-",
                    new_sup, new_ifaces, access, coverage))
    return out


def read_table(path):
    rows = []
    with open(path, "r", encoding="utf-8") as fh:
        head = fh.readline().rstrip("\n")
        if head != TABLE_HEADER:
            raise SystemExit("%s: 表头不是 %r" % (path, TABLE_HEADER))
        for line in fh:
            if not line.strip() or line.startswith("#"):
                continue
            parts = line.rstrip("\n").split("\t")
            if len(parts) != len(COLUMNS):
                raise SystemExit("%s: 列数 %d != %d：%r" % (path, len(parts), len(COLUMNS), line))
            rows.append(tuple(parts))
    return rows


# ---------------------------------------------------------------- libraries


def library_jar_paths(version_json, libraries_root):
    doc = json.load(open(version_json, "r", encoding="utf-8"))
    paths, absent = [], []
    for lib in doc.get("libraries", []):
        artifact = (lib.get("downloads") or {}).get("artifact")
        coord = lib.get("name", "")
        if artifact and artifact.get("path"):
            rel = artifact["path"]
        elif len(coord.split(":")) >= 3:
            g, a, v = coord.split(":")[:3]
            rel = "/".join(g.split(".")) + "/%s/%s/%s-%s.jar" % (a, v, a, v)
        else:
            continue
        path = os.path.join(libraries_root, rel)
        if os.path.exists(path):
            paths.append(path)
        else:
            absent.append(rel)
    return paths, absent


def prefix_index(packages):
    """包前缀（内部名写法，以 / 结尾）→ 命中它的类名集合，用于写覆盖范围。"""
    counts = {}
    for pkg in packages:
        counts[pkg] = counts.get(pkg, 0) + 1
    return counts


def packages_of(classes):
    names = set()
    for c in classes:
        names.add(c)
    return names


# ---------------------------------------------------------------- main


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--version", required=True)
    ap.add_argument("--namespace", required=True)
    ap.add_argument("--jar", help="客户端 jar（混淆或已换名的都行）")
    ap.add_argument("--rename", help="由已有表换命名空间，不读 --jar")
    ap.add_argument("--tiny", help="映射表（tiny v1/v2）；--rename 时是「目标命名空间 → 表命名空间」")
    ap.add_argument("--version-json", help="版本 json：库清单从这里读")
    ap.add_argument("--libraries-root", help="库 jar 根目录")
    ap.add_argument("--full-prefix", action="append", default=["net/minecraft/", "com/mojang/"],
                    help="成员表也完整的包前缀；其余只收类名（names-only）")
    ap.add_argument("--coverage", action="append", default=None,
                    help="逐条声明「类名完整」的前缀（默认只声明 net/minecraft/）：不在前缀下的类归 UNCOVERED，不是 ABSENT。"
                         "**声明比实物大就是假缺口**：客户端 jar 里 com/mojang/ 只有 blaze3d 那 23 个类，"
                         "把 com/mojang/ 声明成完整会把 datafixerupper 的引用全判成「类不存在」。")
    ap.add_argument("--out-dir", default="libs/version-tables")
    ap.add_argument("--generator", default="tools/version-table/gen.py")
    args = ap.parse_args(argv)

    classmap, methodmap, fieldmap = ({}, {}, {})
    if args.tiny:
        classmap, methodmap, fieldmap = read_tiny(args.tiny)

    full = tuple(args.full_prefix)
    if args.rename:
        rows = rename_rows(read_table(args.rename), classmap, methodmap, fieldmap)
        classes = sum(1 for r in rows if r[0] == "CLASS")
        source_kind = "renamed-table"
        source_detail = {"source.table": os.path.basename(args.rename)}
    else:
        rows, classes = scan_jar(args.jar, classmap, methodmap, fieldmap, None, full)
        source_kind = "client-jar"
        source_detail = {"source.jar": os.path.basename(args.jar)}

    lib_names = set()
    absent_libs = []
    if args.version_json:
        paths, absent = library_jar_paths(args.version_json, args.libraries_root or "")
        absent_libs = sorted(absent)
        for path in paths:
            with zipfile.ZipFile(path) as z:
                for entry in z.namelist():
                    if entry.endswith(".class") and not entry.startswith("META-INF/"):
                        owner = entry[:-6]
                        lib_names.add(classmap.get(owner, owner))

    class_set = {r[1] for r in rows if r[0] == "CLASS"}
    for name in sorted(lib_names - class_set):
        rows.append(("CLASS", name, "-", "-", "-", "-", "0", "names-only"))
        class_set.add(name)

    rows.sort(key=lambda r: (r[0], r[1], r[3], r[2]))
    body = [TABLE_HEADER]
    body.extend("\t".join(r) for r in rows)
    data = ("\n".join(body) + "\n").encode("utf-8")
    digest = hashlib.sha256(data).hexdigest()

    full_rows = [r for r in rows if r[7] == "full"]
    full_prefixes = sorted({p for p in full})
    os.makedirs(args.out_dir, exist_ok=True)
    stem = "%s-%s-%s" % (args.version, args.namespace, digest[:8])
    tsv_path = os.path.join(args.out_dir, stem + ".tsv")
    with open(tsv_path, "wb") as fh:
        fh.write(data)

    coverage_prefixes = args.coverage if args.coverage else ["net/minecraft/"]
    manifest_path = os.path.join(args.out_dir, "manifest.json")
    entry = {
        "version": args.version,
        "namespace": args.namespace,
        "path": stem + ".tsv",
        "sha256": digest,
        "rows": len(rows),
        "classes": len(class_set),
        "members": sum(1 for r in rows if r[0] != "CLASS"),
        "coverage": [{"prefix": p, "members": True} for p in coverage_prefixes],
        "source": {
            "client.jar": source_detail.get("source.jar", source_detail.get("source.table", "-")),
            "client.classes": str(classes),
            "client.jar.sha256": hashlib.sha256(open(args.jar, "rb").read()).hexdigest() if args.jar else "-",
            "mappings": os.path.basename(args.tiny) if args.tiny else "-",
            "mappings.sha256": (hashlib.sha256(open(args.tiny, "rb").read()).hexdigest()
                                if args.tiny else "-"),
            "libraries.count": str(len(lib_names)),
            "libraries.absent": str(len(absent_libs)),
        },
        "generator": args.generator,
        "generator.version": "1",
    }
    manifest = {"formatVersion": 1, "lineage": [args.version], "tables": [entry]}
    if os.path.exists(manifest_path):
        previous = json.load(open(manifest_path, "r", encoding="utf-8"))
        kept = [t for t in previous.get("tables", [])
                if not (t.get("version") == entry["version"] and t.get("namespace") == entry["namespace"])]
        entry_list = kept + [entry]
        lineage = previous.get("lineage", [])
        for table in entry_list:
            if table["version"] not in lineage:
                lineage.append(table["version"])
        if args.version in lineage and args.version not in lineage[:0]:
            lineage = [v for v in lineage if v in {t["version"] for t in entry_list}]
        manifest = {"formatVersion": 1, "lineage": lineage, "tables": entry_list}
    with open(manifest_path, "w", encoding="utf-8", newline=chr(10)) as fh:
        json.dump(manifest, fh, ensure_ascii=False, indent=2, sort_keys=False)
        fh.write(chr(10))

    print(json.dumps({"table": tsv_path, "sha256": digest, "rows": len(rows),
                      "classes": len(class_set), "members": entry["members"],
                      "libraries": len(lib_names), "libraries.absent": len(absent_libs),
                      "manifest": manifest_path},
                     ensure_ascii=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())
