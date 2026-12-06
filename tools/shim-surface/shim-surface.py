#!/usr/bin/env python3
"""Shim surface baseline generator.

Reads the pinned 1.20.1-47.4.28 library profile, indexes every class under the upstream package
prefixes we shim, projects mojmap/SRG names onto the intermediary namespace with our own mapping
tables (`libs/maps/**`), and writes

  libs/shim-upstream-surface-<sha8>.tsv(.properties)   upstream member-set baseline
  handoffs/shim-surface-gaps.tsv                       difference table (the fill work queue)

Determinism: rows are sorted, the output carries no timestamps and no absolute paths.

Usage:
  python tools/shim-surface/shim-surface.py --repo <repo root> [--libraries <library root>]

`--libraries` defaults to the `D:/Minecraft/meta/libraries` profile root used by this device; every
jar is looked up by its profile-relative path, so a CI checkout only needs the same layout.
"""
import gzip
import hashlib
import io
import json
import re
import struct
import sys
import zipfile
from collections import Counter, defaultdict
from pathlib import Path

ACC_PUBLIC = 0x0001
ACC_PROTECTED = 0x0004
ACC_STATIC = 0x0008
ACC_FINAL = 0x0010
ACC_INTERFACE = 0x0200
ACC_ABSTRACT = 0x0400
ACC_BRIDGE = 0x0040
ACC_SYNTHETIC = 0x1000

PREFIXES = ("net/minecraftforge/", "net/fabricmc/", "org/spongepowered/", "com/electronwill/", "cpw/mods/")
PROFILE = "libs/version-json/1.20.1-47.4.28.json"
MOJMAP_INTERMEDIARY = "libs/maps/mojmap-intermediary-a577a487.tiny"
SRG_INTERMEDIARY = "libs/maps/srg-intermediary-a11f5271.tiny"
FABRIC_API = "upstream-src/fabric-api/fabric-api-0.92.2+1.20.1.jar"


def _constant_pool(data):
    pos = 8
    (count,) = struct.unpack_from(">H", data, pos)
    pos += 2
    utf8, classes = {}, {}
    index = 1
    while index < count:
        tag = data[pos]
        pos += 1
        if tag == 1:
            (length,) = struct.unpack_from(">H", data, pos)
            pos += 2
            utf8[index] = data[pos:pos + length].decode("utf-8", "replace")
            pos += length
        elif tag == 7:
            (name_index,) = struct.unpack_from(">H", data, pos)
            pos += 2
            classes[index] = name_index
        elif tag == 8:
            pos += 2
        elif tag in (3, 4, 9, 10, 11, 12, 17, 18):
            pos += 4
        elif tag in (5, 6):
            pos += 8
            index += 1
        elif tag in (16, 19, 20):
            pos += 2
        elif tag == 15:
            pos += 3
        else:
            raise ValueError("unknown constant pool tag %d" % tag)
        index += 1
    return pos, utf8, classes


def read_class(data):
    """(internal name, class access, {(kind, name, descriptor): access}) with synthetic members dropped."""
    pos, utf8, classes = _constant_pool(data)
    (access, this_class, _super, interface_count) = struct.unpack_from(">HHHH", data, pos)
    pos += 8 + 2 * interface_count

    def skip_attributes(at):
        (count,) = struct.unpack_from(">H", data, at)
        at += 2
        for _ in range(count):
            (length,) = struct.unpack_from(">I", data, at + 2)
            at += 6 + length
        return at

    members = {}
    (field_count,) = struct.unpack_from(">H", data, pos)
    pos += 2
    for _ in range(field_count):
        (flags, name_index, descriptor_index) = struct.unpack_from(">HHH", data, pos)
        pos += 6
        if not flags & ACC_SYNTHETIC:
            members[("F", utf8[name_index], utf8[descriptor_index])] = flags
        pos = skip_attributes(pos)
    (method_count,) = struct.unpack_from(">H", data, pos)
    pos += 2
    for _ in range(method_count):
        (flags, name_index, descriptor_index) = struct.unpack_from(">HHH", data, pos)
        pos += 6
        name = utf8[name_index]
        if not flags & (ACC_SYNTHETIC | ACC_BRIDGE) and name != "<clinit>":
            members[("M", name, utf8[descriptor_index])] = flags
        pos = skip_attributes(pos)
    return utf8[classes[this_class]], access, members


def read_tiny(path):
    lines = Path(path).read_text(encoding="utf-8").splitlines()
    header = lines[0].split("\t")
    if header[0] != "tiny" or header[1] != "2":
        raise SystemExit("not a tiny v2 table: %s" % path)
    classes, methods, fields = {}, {}, {}
    owner = None
    for line in lines[1:]:
        if not line.strip():
            continue
        parts = (line[1:] if line.startswith("\t") else line).split("\t")
        if parts[0] == "c":
            owner = parts[1]
            classes[parts[1]] = parts[2]
        elif parts[0] == "m":
            methods[(owner, parts[2], parts[1])] = parts[3]
        elif parts[0] == "f":
            fields[(owner, parts[2], parts[1])] = parts[3]
        elif parts[0] != "p":
            raise SystemExit("unknown tiny row type %s in %s" % (parts[0], path))
    return classes, methods, fields


def project_descriptor(descriptor, class_map):
    out, index = [], 0
    while index < len(descriptor):
        char = descriptor[index]
        if char == "L":
            end = descriptor.index(";", index)
            name = descriptor[index + 1:end]
            out.append("L" + class_map.get(name, name) + ";")
            index = end + 1
        else:
            out.append(char)
            index += 1
    return "".join(out)


def render_type(descriptor):
    depth = 0
    while descriptor[0] == "[":
        depth += 1
        descriptor = descriptor[1:]
    if descriptor[0] == "L":
        text = descriptor[1:-1]
    else:
        text = {"V": "void", "Z": "boolean", "B": "byte", "C": "char", "S": "short",
                "I": "int", "J": "long", "F": "float", "D": "double"}[descriptor]
    return text + "[]" * depth


def render_declaration(kind, name, descriptor, flags):
    """Readable upstream declaration line, types in the intermediary namespace."""
    modifiers = ["public" if flags & ACC_PUBLIC else "protected"]
    for bit, label in ((ACC_STATIC, "static"), (ACC_FINAL, "final"), (ACC_ABSTRACT, "abstract")):
        if flags & bit:
            modifiers.append(label)
    if kind == "F":
        return "%s %s %s" % (" ".join(modifiers), render_type(descriptor), name)
    arguments = descriptor[1:descriptor.index(")")]
    result = descriptor[descriptor.index(")") + 1:]
    return "%s %s %s(%s)" % (" ".join(modifiers), render_type(result), name,
                             ",".join(render_type(arg) for arg in split_types(arguments)))


def split_types(text):
    parts, index = [], 0
    while index < len(text):
        start = index
        while text[index] == "[":
            index += 1
        if text[index] == "L":
            index = text.index(";", index) + 1
        else:
            index += 1
        parts.append(text[start:index])
    return parts


def read_marks(path):
    """Hand-maintained decisions (deferred/declared-gap/keep) applied on top of the generated table.

    Keeping them in a separate file is what makes the table regenerable: without it, a regeneration
    would wipe every human decision and the table would silently become "everything is fill" again.
    """
    if not path.exists():
        return {}
    marks = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        parts = line.split("	")
        if len(parts) != 7:
            raise SystemExit("marks 行必须是 7 列: %s" % line)
        owner, member, descriptor, disposition, code, thread, reason = parts
        marks[(owner, member, descriptor)] = {"disposition": disposition, "code": code,
                                              "owner": thread, "reason": reason}
    return marks


def sha256(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def collect_upstream(repo, libraries, class_map, srg_methods, srg_fields):
    by_descriptor, by_name = defaultdict(set), defaultdict(set)
    for (_owner, name, descriptor), mapped in srg_methods.items():
        by_descriptor[(name, descriptor)].add(mapped)
        by_name[name].add(mapped)

    profile = json.loads((repo / PROFILE).read_text(encoding="utf-8"))
    jars = []
    for library in profile["libraries"]:
        artifact = library.get("downloads", {}).get("artifact") or {}
        if "path" not in artifact:
            continue
        path = libraries / artifact["path"]
        if path.exists():
            jars.append((library["name"], artifact["path"], path, library["name"].startswith("net.minecraftforge")))
    fabric_api = Path.home() / ".capy" / "work" / FABRIC_API
    if fabric_api.exists():
        jars.append(("net.fabricmc:fabric-api:0.92.2+1.20.1", FABRIC_API, fabric_api, False))

    classes, source, original, unresolved = {}, {}, {}, []
    for name, relative, path, project in jars:
        found = {}

        def scan(archive, allow_nested):
            for entry in archive.namelist():
                if entry.endswith(".class") and not entry.startswith("META-INF/") \
                        and not entry.endswith("module-info.class"):
                    internal = entry[:-6]
                    if internal.startswith(PREFIXES):
                        found[internal] = read_class(archive.read(entry))
                elif allow_nested and entry.startswith("META-INF/jars/") and entry.endswith(".jar"):
                    with zipfile.ZipFile(io.BytesIO(archive.read(entry))) as inner:
                        scan(inner, False)

        with zipfile.ZipFile(path) as archive:
            scan(archive, "fabric-api" in name)
        for owner, _access, members in found.values():
            owner_i = class_map.get(owner, owner) if project else owner
            projected = {}
            for (kind, member, descriptor), flags in members.items():
                descriptor_i = project_descriptor(descriptor, class_map) if project else descriptor
                if project and re.fullmatch(r"[mf]_\d+_", member):
                    if kind == "M" and (owner, member, descriptor) in srg_methods:
                        member_i = srg_methods[(owner, member, descriptor)]
                    elif kind == "F" and (owner, member) in srg_fields:
                        member_i = srg_fields[(owner, member)]
                    elif kind == "M" and len(by_descriptor[(member, descriptor)]) == 1:
                        member_i = next(iter(by_descriptor[(member, descriptor)]))
                    elif kind == "M" and len(by_name[member]) == 1:
                        member_i = next(iter(by_name[member]))
                    else:
                        unresolved.append((owner, kind, member, descriptor))
                        continue
                else:
                    member_i = member
                projected[(kind, member_i, descriptor_i)] = flags
            classes[owner_i] = projected
            source[owner_i] = name
            original[owner_i] = owner
    return classes, source, original, unresolved, jars


def main(argv):
    repo = Path(argv[argv.index("--repo") + 1])
    libraries = Path(argv[argv.index("--libraries") + 1]) if "--libraries" in argv \
        else Path(r"D:/Minecraft/meta/libraries")

    class_map, _methods, _fields = read_tiny(repo / MOJMAP_INTERMEDIARY)
    _c, srg_methods, srg_fields = read_tiny(repo / SRG_INTERMEDIARY)
    upstream, source, upstream_owner, unresolved, jars = collect_upstream(
        repo, libraries, class_map, srg_methods, srg_fields)
    if unresolved:
        print("unresolved SRG member names: %d (not compared, listed below)" % len(unresolved))
        for row in sorted(unresolved)[:20]:
            print("  ", row)

    rows = ["# upstream shim surface baseline; generated by tools/shim-surface/shim-surface.py",
            "# columns: kind\\tclass\\tmember.kind\\tmember\\tdescriptor\\taccess\\tupstream.class\\tsource.jar",
            "# class/member.descriptor are intermediary; upstream.class/member names are mojmap/SRG as shipped",
            "# access is asm opcodes in decimal; only public/protected members are listed"]
    for owner in sorted(upstream):
        upstream_class = upstream_owner[owner]
        rows.append("CLASS\t%s\t\t\t\t0\t%s\t%s" % (owner, upstream_class, source[owner]))
        for (kind, member, descriptor), flags in sorted(upstream[owner].items()):
            if flags & (ACC_PUBLIC | ACC_PROTECTED):
                rows.append("MEMBER\t%s\t%s\t%s\t%s\t%d\t%s\t%s"
                            % (owner, kind, member, descriptor, flags, upstream_class, source[owner]))
    body = "\n".join(rows) + "\n"
    digest = hashlib.sha256(body.encode("utf-8")).hexdigest()
    stem = "shim-upstream-surface-%s" % digest[:8]
    (repo / "libs" / (stem + ".tsv.gz")).write_bytes(gzip.compress(body.encode("utf-8"), mtime=0))

    properties = [
        "# provenance of the shim surface baseline; every consumer checks these numbers",
        "surface=%s.tsv.gz" % stem,
        "surface.sha256=%s" % digest,
        "format=tsv.gz",
        "surface.bytes=%d" % len(body.encode("utf-8")),
        "columns=kind,class,member.kind,member,descriptor,access,upstream.class,source.jar",
        "access.encoding=asm-opcodes-decimal",
        "members.visibility=public,protected",
        "synthetic.members=excluded",
        "generator=tools/shim-surface/shim-surface.py",
        "generator.sha256=%s" % sha256(Path(__file__)),
        "namespace=intermediary",
        "profile=%s" % PROFILE,
        "profile.sha256=%s" % sha256(repo / PROFILE),
        "mappings.class=%s" % Path(MOJMAP_INTERMEDIARY).name,
        "mappings.class.sha256=%s" % sha256(repo / MOJMAP_INTERMEDIARY),
        "mappings.member=%s" % Path(SRG_INTERMEDIARY).name,
        "mappings.member.sha256=%s" % sha256(repo / SRG_INTERMEDIARY),
    ]
    for name, relative, path, _project in jars:
        members = sum(1 for owner in upstream if source[owner] == name)
        if members:
            properties.append("jar.%s=%s sha256=%s classes=%d" % (name, relative, sha256(path), members))
    properties.append("classes=%d" % len(upstream))
    properties.append("members=%d" % sum(1 for owner in upstream for (kind, member, descriptor), flags
                                         in upstream[owner].items() if flags & (ACC_PUBLIC | ACC_PROTECTED)))
    properties.append("srg.unresolved=%d" % len(unresolved))
    (repo / "libs" / (stem + ".properties")).write_text("\n".join(properties) + "\n", encoding="utf-8", newline="\n")

    print("baseline: %s  classes=%d members=%d"
          % (stem, len(upstream), int(properties[-2].split("=")[1])))

    if "--classes" not in argv:
        return
    classes_dir = Path(argv[argv.index("--classes") + 1])
    ours = {}
    for path in sorted(classes_dir.rglob("*.class")):
        internal = path.relative_to(classes_dir).as_posix()[:-6]
        if not internal.startswith(PREFIXES):
            continue
        name, _access, members = read_class(path.read_bytes())
        ours[name] = members

    def visible(members):
        return {key for key, flags in members.items() if flags & (ACC_PUBLIC | ACC_PROTECTED)}

    marks = read_marks(repo / "handoffs" / "shim-surface-marks.tsv")
    header = [
        "# shim surface gap table; regenerated by tools/shim-surface/shim-surface.py --classes <dir>",
        "# columns: " + "TAB".join(["kind", "class", "class.upstream", "member", "descriptor",
                                    "upstream_decl", "refs", "disposition", "code", "owner", "reason"]),
        "# disposition: fill (work queue, gate red) | deferred (owner thread) | declared-gap (code+reason)"
        " | keep (extra member we need) | absent-class (upstream type we do not provide)"
        " | own-class (our own class, not an upstream type)",
        "# refs: mod bytecode reference count, not computed by this generator (left as -)",
        "# member/descriptor are intermediary; class.upstream is the mojmap name the jar ships",
    ]
    marks = read_marks(repo / "handoffs" / "shim-surface-marks.tsv")
    header = [line.replace("TAB", "	") for line in header]
    table = list(header)
    counts = Counter()
    marks_used = []

    def row(kind, owner, upstream_class, member, descriptor, declaration, disposition, code, reason):
        mark = marks.get((owner, member, descriptor))
        if mark is not None:
            marks_used.append((owner, member, descriptor))
            return "	".join([kind, owner, upstream_class, member, descriptor, declaration, "-",
                              mark["disposition"], mark["code"], mark["owner"], mark["reason"]])
        return "	".join([kind, owner, upstream_class, member, descriptor, declaration, "-",
                          disposition, code, "", reason])

    for name in sorted(ours):
        mem = ours[name]
        upstream_class = upstream_owner.get(name, "")
        if name not in upstream:
            table.append(row("CLASS", name, "", "", "", "", "own-class", "CLASS_NOT_UPSTREAM",
                             "上游基线的 jar 里没有这个类：要么是我们自己的实现助手，要么基线的 jar 不全"))
            counts["own-class"] += 1
            continue
        up = upstream[name]
        uvis, ovis = visible(up), visible(mem)
        for key in sorted(uvis - ovis):
            kind, member, descriptor = key
            table.append(row("MEMBER", name, upstream_class, member, descriptor,
                             render_declaration(kind, member, descriptor, up[key]),
                             "fill", "SHIM_MEMBER_ABSENT", ""))
            counts["missing"] += 1
        for key in sorted(ovis - uvis):
            kind, member, descriptor = key
            table.append(row("MEMBER", name, upstream_class, member, descriptor, "", "fill",
                             "SHIM_MEMBER_EXTRA", ""))
            counts["extra"] += 1
    for name in sorted(upstream):
        if name in ours:
            continue
        table.append(row("CLASS", name, upstream_owner[name], "", "", "", "absent-class",
                         "SHIM_CLASS_NOT_PROVIDED",
                         "上游有该类型、我们没有：模组链接到它会 NoClassDefFoundError"))
        counts["absent-class"] += 1
    (repo / "handoffs" / "shim-surface-gaps.tsv").write_text(
        chr(10).join(table) + chr(10), encoding="utf-8", newline=chr(10))
    print("gap table: missing=%d extra=%d absent-class=%d own-class=%d marks=%d"
          % (counts["missing"], counts["extra"], counts["absent-class"], counts["own-class"], len(marks)))
    unused = sorted(set(marks) - set(marks_used))
    if unused:
        print("unused marks (the difference they name no longer exists — delete them): %d" % len(unused))
        for entry in unused[:20]:
            print("  ", entry)


main(sys.argv)
