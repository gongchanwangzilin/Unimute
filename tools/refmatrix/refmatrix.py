#!/usr/bin/env python3
"""Reference matrix: what the 1.20.1 corpus links against, and who on our side provides it.

Reads the extracted corpus (class files plus nested JiJ jars), collects every class / field / method
reference whose owner is one of the upstream package prefixes we are supposed to provide, and answers
per reference whether we provide it from

  patch    a row registered in ForgeVanillaPatchTable (member appended to a vanilla class)
  shim     a class/member we compiled ourselves (read from our built entry jar: bytes, not source)
  vanilla  the member is already in the vanilla 1.20.1 jar we load (the patch base)
  absent   none of the above -> root-cause queue

Names are canonicalised into the intermediary namespace with libs/maps/**: mojmap and SRG class names,
member names and descriptors all project onto the same key, so a Forge reference (mojmap class + SRG
member) and a Fabric reference (intermediary) land on one row when they mean the same thing.

Only the standard library; no gradle, no JVM, no full-disk walk. Deterministic: rows sorted, no
timestamps, no absolute paths in the outputs.

Usage:
  python tools/refmatrix/refmatrix.py --repo . \
      --corpus ~/.capy/work/corpus-scan \
      --shim-jar ~/.capy/work/dist-out/4647b884/unimute-loader.jar

Outputs (under --out, default <repo>/handoffs):
  refmatrix.tsv           kind owner name descriptor artifacts count
  refmatrix-verdict.tsv   owner name descriptor provider artifacts count evidence
  refmatrix-meta.txt      input identities (jar/map shas, counts, missing corpus entries)
"""
import argparse
import hashlib
import os
import re
import struct
import sys
import zipfile
from collections import defaultdict
from pathlib import Path

PREFIXES = (
    "net/minecraft/",
    "net/minecraftforge/",
    "net/fabricmc/",
    "org/spongepowered/",
    "com/electronwill/",
    "org/apache/logging/",
)

MOJMAP_INTERMEDIARY = "libs/maps/mojmap-intermediary-a577a487.tiny"
MOJMAP_SRG = "libs/maps/mojmap-srg-780bea7c.tiny"
SRG_INTERMEDIARY = "libs/maps/srg-intermediary-a11f5271.tiny"
VANILLA_JAR = "libs/minecraft-1.20.1-intermediary.jar"
FORGE_SURFACE = "libs/forge-47.4.28-surface-13da5fdc.tsv"
PATCH_TABLE = "src/main/java/dev/unimute/inject/patch/ForgeVanillaPatchTable.java"
PATCH_TABLE_EXPECTED_ROWS = 8

JDK_NAMES = {
    "add", "addAll", "remove", "removeAll", "retainAll", "clear", "contains", "containsAll", "get",
    "set", "size", "isEmpty", "iterator", "listIterator", "indexOf", "lastIndexOf", "subList",
    "toArray", "equals", "hashCode", "toString", "clone", "ordinal", "name", "compareTo",
    "stream", "parallelStream", "forEach", "spliterator", "removeIf", "sort", "replaceAll",
    "containsKey", "containsValue", "keySet", "values", "entrySet", "put", "putAll", "getOrDefault",
}

JDK_MEMBERS = {
    ("toString", "()Ljava/lang/String;"), ("equals", "(Ljava/lang/Object;)Z"), ("hashCode", "()I"),
    ("getClass", "()Ljava/lang/Class;"), ("clone", "()Ljava/lang/Object;"), ("ordinal", "()I"),
    ("name", "()Ljava/lang/String;"), ("values", "()[Ljava/lang/Object;"),
    ("addSuppressed", "(Ljava/lang/Throwable;)V"), ("getSuppressed", "()[Ljava/lang/Throwable;"),
    ("printStackTrace", "()V"), ("setDaemon", "(Z)V"), ("isDaemon", "()Z"), ("interrupt", "()V"),
}

SRG_RE = re.compile(r"^(?:m|f|func|field)_\d+_?$|^(?:func|field)_\d+_[A-Za-z_]+$")


# ---------------------------------------------------------------- class files


def parse_class(data):
    """Return (this_name, super_name, interfaces, class_refs, field_refs, method_refs, declared).

    declared is a set of (name, descriptor, 'field'|'method'). Reads only the constant pool and the
    field/method tables; attributes are skipped by length.
    """
    if len(data) < 10 or data[:4] != b"\xca\xfe\xba\xbe":
        raise ValueError("not a class file")
    pos = 8
    (count,) = struct.unpack_from(">H", data, pos)
    pos += 2
    utf8 = [None] * count
    class_idx = [0] * count
    nat = [None] * count
    refs_field, refs_method, refs_class = [], [], []
    i = 1
    while i < count:
        tag = data[pos]
        pos += 1
        if tag == 1:
            (n,) = struct.unpack_from(">H", data, pos)
            utf8[i] = data[pos + 2:pos + 2 + n].decode("utf-8", "replace")
            pos += 2 + n
        elif tag in (3, 4):
            pos += 4
        elif tag in (5, 6):
            pos += 8
            i += 1
        elif tag == 7:
            (ci,) = struct.unpack_from(">H", data, pos)
            class_idx[i] = ci
            refs_class.append(ci)
            pos += 2
        elif tag == 8:
            pos += 2
        elif tag == 9:
            ci, ni = struct.unpack_from(">HH", data, pos)
            refs_field.append((ci, ni))
            pos += 4
        elif tag in (10, 11):
            ci, ni = struct.unpack_from(">HH", data, pos)
            refs_method.append((ci, ni))
            pos += 4
        elif tag == 12:
            ni, di = struct.unpack_from(">HH", data, pos)
            nat[i] = (utf8[ni], utf8[di])
            pos += 4
        elif tag == 15:
            pos += 3
        elif tag in (16, 19, 20):
            pos += 2
        elif tag in (17, 18):
            pos += 4
        else:
            raise ValueError("bad constant pool tag %d" % tag)
        i += 1
    (_access, this_class, super_class, if_count) = struct.unpack_from(">HHHH", data, pos)
    pos += 8
    interfaces = [utf8[class_idx[struct.unpack_from(">H", data, pos + 2 * k)[0]]]
                  for k in range(if_count)]
    interfaces = [i for i in interfaces if i]
    pos += 2 * if_count
    declared = set()
    for kind in ("field", "method"):
        (n,) = struct.unpack_from(">H", data, pos)
        pos += 2
        for _ in range(n):
            (_acc, name_i, desc_i, attr_n) = struct.unpack_from(">HHHH", data, pos)
            pos += 8
            declared.add((utf8[name_i], utf8[desc_i], kind))
            for _ in range(attr_n):
                (_an, alen) = struct.unpack_from(">HI", data, pos)
                pos += 6 + alen
    this_name = utf8[class_idx[this_class]]
    super_name = utf8[class_idx[super_class]] if class_idx[super_class] else None
    class_refs = {utf8[c] for c in refs_class if utf8[c]}
    class_refs.add(this_name)

    def resolve(pairs):
        out = set()
        for ci, ni in pairs:
            owner = utf8[class_idx[ci]]
            entry = nat[ni]
            if owner and entry and entry[0] and entry[1] is not None:
                out.add((owner, entry[0], entry[1]))
        return out

    return (this_name, super_name, interfaces, class_refs,
            resolve(refs_field), resolve(refs_method), declared)


def descriptor_classes(desc):
    out = []
    i = 0
    while i < len(desc):
        if desc[i] == "L":
            j = desc.find(";", i)
            if j < 0:
                break
            out.append(desc[i + 1:j])
            i = j + 1
        else:
            i += 1
    return out


def remap_desc(desc, cmap):
    if not desc or "L" not in desc:
        return desc
    out, i = [], 0
    while i < len(desc):
        if desc[i] == "L":
            j = desc.find(";", i)
            if j < 0:
                out.append(desc[i:])
                break
            out.append("L" + cmap.get(desc[i + 1:j], desc[i + 1:j]) + ";")
            i = j + 1
        else:
            out.append(desc[i])
            i += 1
    return "".join(out)


# ---------------------------------------------------------------- tiny mappings


def read_tiny(path):
    classes, members, cur = {}, {}, None
    with open(path, "r", encoding="utf-8") as fh:
        for line in fh:
            if line.startswith("c\t"):
                parts = line.rstrip("\n").split("\t")
                if len(parts) >= 3:
                    classes[parts[1]] = parts[2]
                    cur = parts[1]
            elif line.startswith("\tm\t") or line.startswith("\tf\t"):
                parts = line.rstrip("\n").split("\t")
                if len(parts) >= 5 and cur is not None:
                    members[(cur, parts[3], parts[2])] = parts[4]
    return classes, members


class Mapper:
    def __init__(self, repo, meta):
        self.m2i_cls, self.m2i_mem = read_tiny(repo / MOJMAP_INTERMEDIARY)
        self.m2s_cls, m2s_mem = read_tiny(repo / MOJMAP_SRG)
        # srg -> mojmap, so an SRG name the srg->intermediary table does not carry can still be
        # resolved through the mojmap side.
        self.srg2moj = {(owner, srg, desc): moj
                        for (owner, moj, desc), srg in m2s_mem.items()}
        self.s2i_cls, self.s2i_mem = read_tiny(repo / SRG_INTERMEDIARY)
        self.s2i_byname = defaultdict(set)
        self.s2i_global = defaultdict(set)
        for (owner, name, desc), inter in self.s2i_mem.items():
            self.s2i_byname[(owner, name)].add(inter)
            self.s2i_global[(name, desc)].add(inter)
        self.m2i_byname = defaultdict(set)
        self.mojmap_of = {}
        for (owner, name, desc), inter in self.m2i_mem.items():
            self.m2i_byname[(owner, name)].add(inter)
            self.mojmap_of[(self.m2i_cls.get(owner, owner), inter,
                            remap_desc(desc, self.m2i_cls))] = name
        self.s2i_by_name_all = defaultdict(set)
        for (_owner, name, _d), inter in self.s2i_mem.items():
            self.s2i_by_name_all[name].add(inter)
        self.i2s = {}
        for srg_cls, inter_cls in self.s2i_cls.items():
            self.i2s.setdefault(inter_cls, srg_cls)
        self.vanilla = None
        self.desc_cache = {}
        self.unmapped_classes = set()
        self.unmapped_members = set()
        meta.append("maps.mojmap-intermediary.classes=%d" % len(self.m2i_cls))
        meta.append("maps.mojmap-intermediary.members=%d" % len(self.m2i_mem))
        meta.append("maps.mojmap-srg.classes=%d" % len(self.m2s_cls))
        meta.append("maps.srg-intermediary.members=%d" % len(self.s2i_mem))

    def owner(self, o):
        hit = self.m2i_cls.get(o)
        if hit is None:
            if "/" in o and not o.startswith(("net/minecraft/", "com/mojang/", "java/", "javax/",
                                               "jdk/", "sun/")):
                return o
            self.unmapped_classes.add(o)
            return o
        return hit

    def member(self, owner, name, desc, kind="method"):
        """Canonicalise one member reference into the intermediary namespace.

        Resolution order: exact (owner, name, desc) -> unique (owner, name) -> SRG id on the owner or
        any ancestor (a jar may name the subclass while the member is declared higher up) -> mojmap
        name on any ancestor -> unchanged name.
        """
        owner_i = self.owner(owner)
        desc_i = self.desc(desc, self.m2i_cls)
        hit = self.m2i_mem.get((owner, name, desc))
        if hit is not None and self._exists(owner_i, hit, desc_i, kind):
            return hit
        cands = self.m2i_byname.get((owner, name))
        if cands:
            live = [c for c in sorted(cands) if self._exists(owner_i, c, desc_i, kind)]
            if len(live) == 1:
                return live[0]
        if name.startswith(("method_", "field_", "comp_")):
            return name
        ancestors = self._ancestors(owner_i) if self.vanilla is not None else [owner_i]
        if SRG_RE.match(name):
            srg_desc = self.desc(desc, self.m2s_cls)
            for anc in ancestors:
                srg_owner = self.i2s.get(anc)
                if srg_owner is None:
                    continue
                hit = self.s2i_mem.get((srg_owner, name, srg_desc))
                if hit is not None and self._exists(anc, hit, desc_i, kind):
                    return hit
                same = self.s2i_byname.get((srg_owner, name))
                if same and len(same) == 1:
                    return next(iter(same))
            cands = self.s2i_global.get((name, srg_desc))
            if cands:
                live = [c for c in sorted(cands) if self._exists(owner_i, c, desc_i, kind)]
                if len(live) == 1:
                    return live[0]
            moj = self.srg2moj.get((owner, name, desc))
            if moj is not None:
                hit = self.m2i_mem.get((owner, moj, desc))
                if hit is not None and self._exists(owner_i, hit, desc_i, kind):
                    return hit
            # last resort: the merged map carries rows for several MC versions, so pick the candidate
            # that actually exists in the 1.20.1 hierarchy.
            live = [c for c in sorted(self.s2i_by_name_all.get(name, ()))
                    if self._exists(owner_i, c, desc_i, kind)]
            if len(live) == 1:
                return live[0]
        for anc in ancestors:
            entry = self.vanilla.get(anc) if self.vanilla else None
            if entry is None:
                continue
            for mname, mdesc, _kind in entry["members"]:
                if mdesc == desc_i and self.mojmap_of.get((anc, mname, desc_i)) == name:
                    return mname
        if owner.startswith(("net/minecraft/", "com/mojang/")):
            self.unmapped_members.add((owner, name, desc))
        return name

    def _exists(self, owner_i, name, desc, kind):
        if self.vanilla is None:
            return False
        return lookup_member(self.vanilla, owner_i, name, desc, kind) is not None

    def _ancestors(self, owner_i):
        seen, order, queue = set(), [], [owner_i]
        while queue:
            cur = queue.pop(0)
            if cur in seen:
                continue
            seen.add(cur)
            order.append(cur)
            entry = self.vanilla.get(cur) if self.vanilla else None
            if entry:
                if entry["super"]:
                    queue.append(entry["super"])
                queue.extend(entry["interfaces"])
        return order

    def desc(self, d, cmap):
        key = (id(cmap), d)
        v = self.desc_cache.get(key)
        if v is None:
            v = remap_desc(d, cmap)
            self.desc_cache[key] = v
        return v


# ---------------------------------------------------------------- patch table (Java literals)


def strip_comments(text):
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    return re.sub(r"//[^\n]*", "", text)


def balanced(text, start):
    """text[start] == '('; return (inner, index_after_close)."""
    depth, in_str, esc, i = 0, False, False, start
    while i < len(text):
        ch = text[i]
        if in_str:
            if esc:
                esc = False
            elif ch == "\\":
                esc = True
            elif ch == '"':
                in_str = False
        elif ch == '"':
            in_str = True
        elif ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                return text[start + 1:i], i + 1
        i += 1
    raise ValueError("unbalanced")


def split_top(text):
    parts, depth, cur, in_str, esc = [], 0, [], False, False
    for ch in text:
        if in_str:
            cur.append(ch)
            if esc:
                esc = False
            elif ch == "\\":
                esc = True
            elif ch == '"':
                in_str = False
            continue
        if ch == '"':
            in_str = True
            cur.append(ch)
        elif ch in "([{":
            depth += 1
            cur.append(ch)
        elif ch in ")]}":
            depth -= 1
            cur.append(ch)
        elif ch == "," and depth == 0:
            parts.append("".join(cur))
            cur = []
        else:
            cur.append(ch)
    tail = "".join(cur)
    if tail.strip():
        parts.append(tail)
    return parts


def literal(expr):
    lits = re.findall(r'"((?:[^"\\]|\\.)*)"', expr)
    return "".join(lits) if lits else None


def parse_patch_table(path):
    text = strip_comments(Path(path).read_text(encoding="utf-8"))
    varmap = {}
    for m in re.finditer(r"Member\s+(\w+)\s*=\s*new\s+ClassPatchAppender\.Member\(", text):
        inner, _ = balanced(text, m.end() - 1)
        args = split_top(inner)
        if len(args) >= 2:
            varmap[m.group(1)] = (literal(args[0]), literal(args[1]))
    rows = []
    for m in re.finditer(r"new\s+Entry\(", text):
        inner, _ = balanced(text, m.end() - 1)
        args = split_top(inner)
        if len(args) < 6:
            continue
        target, official, donor = literal(args[0]), literal(args[1]), literal(args[2])
        members = []
        lp = args[3].find("(")
        if lp >= 0:
            list_inner, _ = balanced(args[3], lp)
            for item in split_top(list_inner):
                item = item.strip()
                if item.startswith("new ClassPatchAppender.Member"):
                    margs = split_top(balanced(item, item.find("("))[0])
                    if len(margs) >= 2:
                        members.append((literal(margs[0]), literal(margs[1])))
                elif re.fullmatch(r"\w+", item) and item in varmap:
                    members.append(varmap[item])
        if target and members:
            rows.append({
                "target": target,
                "official": official,
                "donor": donor,
                "members": members,
                "kind": "INTERFACE_DEFAULT" if "INTERFACE_DEFAULT" in args[4] else "PATCHED_MEMBER",
                "declaredBy": literal(args[5]) if len(args) > 5 else target,
            })
    return rows


# ---------------------------------------------------------------- inputs


def index_jar(path):
    """owner -> {'super','interfaces','members'} for one jar."""
    classes = {}
    with zipfile.ZipFile(path) as zf:
        for info in zf.infolist():
            if not info.filename.endswith(".class"):
                continue
            try:
                this, sup, ifaces, _cr, _fr, _mr, declared = parse_class(zf.read(info))
            except Exception as exc:  # noqa: BLE001
                print("WARN unreadable %s!/%s: %s" % (Path(path).name, info.filename, exc), file=sys.stderr)
                continue
            classes[this] = {"super": sup, "interfaces": ifaces, "members": declared}
    return classes


def reaches_java(index, owner):
    """True when the vanilla hierarchy of `owner` runs into a JDK class (java/**)."""
    seen, queue = set(), [owner]
    while queue:
        cur = queue.pop(0)
        if cur in seen:
            continue
        seen.add(cur)
        if cur.startswith(("java/", "javax/")):
            return True
        entry = index.get(cur)
        if entry is None:
            if cur.startswith(("java/", "javax/", "jdk/", "sun/")):
                return True
            continue
        if entry["super"]:
            queue.append(entry["super"])
        queue.extend(entry["interfaces"])
    return False


def index_libraries(paths):
    """owner -> {'super','interfaces','members'} merged over every shipped library jar."""
    out = {}
    for path in paths:
        out.update(index_jar(path))
    return out


_LOOKUP_CACHE = {}


def index_jars_filtered(paths, prefixes):
    """Index only entries whose class path starts with one of our prefixes (keeps the 168 launch jars cheap)."""
    out = {}
    for path in paths:
        try:
            with zipfile.ZipFile(path) as zf:
                for info in zf.infolist():
                    fn = info.filename
                    if not fn.endswith(".class") or not fn.startswith(prefixes):
                        continue
                    try:
                        this, sup, ifaces, _cr, _fr, _mr, dec = parse_class(zf.read(info))
                    except Exception:  # noqa: BLE001 - a broken library class is not our concern
                        continue
                    out[this] = {"super": sup, "interfaces": ifaces, "members": dec}
        except Exception:  # noqa: BLE001
            continue
    return out


def profile_library_jars(repo, library_root, meta):
    """Resolve the 1.20.1 Forge profile's library paths against a library root, when present."""
    profile = repo / "libs" / "version-json" / "1.20.1-47.4.28.json"
    if not profile.is_file():
        meta.append("profile.absent=%s" % profile.name)
        return []
    import json
    data = json.loads(profile.read_text(encoding="utf-8"))
    root = Path(library_root)
    jars, missing = [], 0
    for lib in data.get("libraries", []):
        rel = lib.get("path") or (lib.get("downloads", {}).get("artifact", {}) or {}).get("path")
        name = lib.get("name", "")
        if not rel and name:
            parts = name.split(":")
            if len(parts) == 3:
                g, a, v = parts
                rel = "%s/%s/%s/%s-%s.jar" % (g.replace(".", "/"), a, v, a, v)
        if not rel:
            continue
        p = root / rel
        if p.is_file():
            jars.append(p)
        else:
            missing += 1
    meta.append("profile.libraries=%d" % len(jars))
    meta.append("profile.libraries.missing=%d" % missing)
    return jars


def family(owner):
    if owner.startswith("net/minecraftforge/"):
        return "forge"
    if owner.startswith("net/fabricmc/fabric/"):
        return "fabric-api"
    if owner.startswith("net/fabricmc/"):
        return "fabric-loader"
    if owner.startswith("net/minecraft/"):
        return "vanilla"
    if owner.startswith("org/spongepowered/"):
        return "mixin"
    if owner.startswith("org/apache/logging/"):
        return "log4j"
    if owner.startswith("com/electronwill/"):
        return "nightconfig"
    return "other"


def lookup_member(index, owner, name, desc, kind):
    """Resolve a member through superclasses and interfaces (inherited members are provided too)."""
    key = (id(index), owner, name, desc, kind)
    if key in _LOOKUP_CACHE:
        return _LOOKUP_CACHE[key]
    _LOOKUP_CACHE[key] = _lookup_member_uncached(index, owner, name, desc, kind)
    return _LOOKUP_CACHE[key]


def _lookup_member_uncached(index, owner, name, desc, kind):
    seen, queue = set(), [owner]
    while queue:
        cur = queue.pop(0)
        if cur in seen:
            continue
        seen.add(cur)
        entry = index.get(cur)
        if entry is None:
            continue
        if (name, desc, kind) in entry["members"]:
            return cur
        if entry["super"]:
            queue.append(entry["super"])
        queue.extend(entry["interfaces"])
    return None


def scan_artifact(root):
    """Collect references and the artifact's own declared classes in one pass."""
    class_refs, field_refs, method_refs = set(), set(), set()
    declared = {}
    jars = []

    def take(this, sup, ifaces, cr, fr, mr, dec):
        class_refs.update(cr)
        field_refs.update(fr)
        method_refs.update(mr)
        if this:
            declared[this] = {"super": sup, "interfaces": ifaces, "members": dec}

    for dirpath, _dirs, files in os.walk(root):
        for name in files:
            if name.endswith(".class"):
                p = Path(dirpath, name)
                try:
                    take(*parse_class(p.read_bytes()))
                except Exception as exc:  # noqa: BLE001
                    print("WARN unreadable %s: %s" % (p, exc), file=sys.stderr)
            elif name.endswith(".jar"):
                jars.append(Path(dirpath, name))
    for jar in sorted(jars):
        try:
            with zipfile.ZipFile(jar) as zf:
                for info in zf.infolist():
                    if not info.filename.endswith(".class"):
                        continue
                    take(*parse_class(zf.read(info)))
        except Exception as exc:  # noqa: BLE001
            print("WARN unreadable nested jar %s: %s" % (jar, exc), file=sys.stderr)
    return class_refs, field_refs, method_refs, declared


def read_forge_surface(path):
    """Return (exact, by_name): (class, member, descriptor) -> kind and (class, member) -> kind."""
    exact, by_name = {}, {}
    if not path.is_file():
        return exact, by_name
    with open(path, "r", encoding="utf-8") as fh:
        for line in fh:
            if line.startswith("#"):
                continue
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 4:
                exact[(parts[1], parts[2], parts[3])] = parts[0]
                by_name.setdefault((parts[1], parts[2]), parts[0])
    return exact, by_name


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--repo", default=".")
    ap.add_argument("--corpus", default=str(Path.home() / ".capy" / "work" / "corpus-scan"))
    ap.add_argument("--shim-jar", default=str(Path.home() / ".capy" / "work" / "dist-out" / "4647b884"
                                             / "unimute-loader.jar"))
    ap.add_argument("--out", default=None)
    ap.add_argument("--group", action="append", default=None)
    ap.add_argument("--manifest", default="scripts/corpus-1201.tsv")
    ap.add_argument("--library-root", default="D:/Minecraft/meta/libraries")
    ap.add_argument("--tree-sha", default="auto")
    args = ap.parse_args()

    repo = Path(args.repo).resolve()
    out = Path(args.out) if args.out else repo / "handoffs"
    out.mkdir(parents=True, exist_ok=True)
    meta = []

    corpus = Path(args.corpus)
    groups = args.group or ["create", "maid", "overall", "render"]
    artifacts = []
    for g in groups:
        gd = corpus / g
        if not gd.is_dir():
            meta.append("corpus.group.missing=%s" % g)
            continue
        for d in sorted(p for p in gd.iterdir() if p.is_dir()):
            artifacts.append((g, d.name, d))
    meta.append("corpus.root=%s" % corpus.name)
    tree = args.tree_sha
    if tree == "auto":
        import subprocess
        try:
            tree = subprocess.run(["git", "-C", str(repo), "rev-parse", "HEAD"],
                                  capture_output=True, text=True, timeout=20).stdout.strip() or "unknown"
        except Exception:  # noqa: BLE001
            tree = "unknown"
    meta.append("tree.sha=%s" % tree)
    meta.append("corpus.groups=%s" % ",".join(groups))
    meta.append("corpus.artifacts=%d" % len(artifacts))

    mpath = repo / args.manifest
    if mpath.is_file():
        want = []
        for line in mpath.read_text(encoding="utf-8").splitlines()[1:]:
            parts = line.split("\t")
            if len(parts) >= 2:
                want.append((parts[0], parts[1][:-4] if parts[1].endswith(".jar") else parts[1]))
        have = {(g, p.name) for g in groups for p in (corpus / g).iterdir() if (corpus / g).is_dir() and p.is_dir()}
        missing = [w for w in want if w not in have]
        meta.append("manifest.entries=%d" % len(want))
        meta.append("manifest.missing=%d" % len(missing))
        for g, f in missing:
            meta.append("manifest.missing.entry=%s/%s" % (g, f))

    mapper = Mapper(repo, meta)
    vanilla = index_jar(repo / VANILLA_JAR)
    mapper.vanilla = vanilla

    raw = defaultdict(set)  # (kind, owner, name, desc) -> set of artifacts
    resolved_key = {}       # (kind, owner, name, desc) -> name was mapped, not left as-is
    corpus_index = {}       # classes declared by the artifacts in this batch
    corpus_owner = {}       # class -> first artifact that declares it
    for g, name, root in artifacts:
        cr, fr, mr, declared = scan_artifact(root)
        art = "%s/%s" % (g, name)
        for owner in cr:
            if owner.startswith(PREFIXES):
                raw[("class", mapper.owner(owner), "", "")].add(art)
        for kind, refs in (("field", fr), ("method", mr)):
            for owner, mname, desc in refs:
                if not owner.startswith(PREFIXES):
                    continue
                cname = mapper.member(owner, mname, desc, kind)
                key = (kind, mapper.owner(owner), cname, mapper.desc(desc, mapper.m2i_cls))
                raw[key].add(art)
                literal_ns = not owner.startswith(("net/minecraft/", "com/mojang/"))
                resolved_key[key] = resolved_key.get(key, False) or (
                    cname != mname or literal_ns or mname.startswith(("method_", "field_", "comp_"))
                    or mname in ("<init>", "<clinit>"))
        for owner, entry in declared.items():
            if owner in corpus_index:
                continue
            corpus_index[owner] = entry
            corpus_owner[owner] = art
        print("scanned %s refs=%d classes=%d" % (art, len(cr) + len(fr) + len(mr), len(declared)),
              file=sys.stderr)

    meta.append("refs.member.unmapped.distinct=%d" % len(mapper.unmapped_members))
    meta.append("refs.class.unmapped.distinct=%d" % len(mapper.unmapped_classes))
    meta.append("corpus.declared.classes=%d" % len(corpus_index))

    shim_path = Path(args.shim_jar)
    shim = index_jar(shim_path)
    lib_paths = sorted((repo / "libs").glob("*.jar"))
    profile_jars = profile_library_jars(repo, args.library_root, meta)
    libraries = index_jars_filtered(lib_paths + profile_jars, PREFIXES)
    meta.append("libraries.jars=%d" % (len(lib_paths) + len(profile_jars)))
    meta.append("libraries.prefix.classes=%d" % len(libraries))
    meta.append("vanilla.classes=%d" % len(vanilla))
    meta.append("vanilla.jar.path=%s" % VANILLA_JAR)
    meta.append("vanilla.jar.sha256=%s" % sha256_file(repo / VANILLA_JAR))
    meta.append("shim.classes=%d" % len(shim))
    meta.append("shim.jar.path=%s" % shim_path.name)
    meta.append("shim.jar.sha256=%s" % sha256_file(shim_path))
    try:
        with zipfile.ZipFile(shim_path) as zf:
            props = zf.read("unimute-build.properties").decode("utf-8", "replace")
        for line in props.splitlines():
            if line.startswith("sha="):
                meta.append("shim.jar.build.sha=%s" % line[4:].strip())
    except KeyError:
        meta.append("shim.jar.build.sha=absent")

    surface, surface_by_name = read_forge_surface(repo / FORGE_SURFACE)
    meta.append("forge.surface.rows=%d" % len(surface))
    patch_rows = parse_patch_table(repo / PATCH_TABLE)
    patch_members, patch_desc_only = {}, {}
    for row in patch_rows:
        for mname, mdesc in row["members"]:
            patch_members[(row["target"], mname, mdesc)] = row
            patch_desc_only.setdefault((row["target"], mdesc), []).append((mname, row))
    meta.append("patch.rows=%d" % len(patch_rows))
    meta.append("patch.members=%d" % len(patch_members))
    if len(patch_rows) != PATCH_TABLE_EXPECTED_ROWS:
        meta.append("patch.rows.unexpected=%d(expected %d)" % (len(patch_rows), PATCH_TABLE_EXPECTED_ROWS))

    # One index for resolution (member sets unioned, hierarchy from the first source) so a class that
    # several sources ship is asked for every member any of them declares; attribution is per member.
    combined = {}
    for idx in (vanilla, shim, corpus_index, libraries):
        for owner, entry in idx.items():
            cur = combined.get(owner)
            if cur is None:
                combined[owner] = {"super": entry["super"], "interfaces": list(entry["interfaces"]),
                                   "members": set(entry["members"])}
            else:
                cur["members"] |= entry["members"]

    def source_of(owner):
        if owner in vanilla:
            return "vanilla"
        if owner in corpus_index:
            return "corpus"
        if owner in shim:
            return "shim"
        if owner in libraries:
            return "library"
        return None

    verdicts = []
    for (kind, owner, mname, desc), arts in raw.items():
        count = len(arts)
        art_list = ",".join(sorted(arts)[:3])
        src = source_of(owner)
        if kind == "class":
            if src:
                prov = src
                ev = "class-in-" + src + ("-jar" if src in ("vanilla", "library") else "")
            else:
                prov, ev = "absent", "class-in-neither"
        else:
            hit = lookup_member(combined, owner, mname, desc, kind)
            hit_from = None
            if hit is not None:
                for prov_name, idx in (("vanilla", vanilla), ("shim", shim),
                                       ("corpus", corpus_index), ("library", libraries)):
                    if (mname, desc, kind) in idx.get(hit, {"members": set()})["members"]:
                        hit_from = prov_name
                        break
                hit_from = hit_from or source_of(hit) or "unknown"
            if (owner, mname, desc) in patch_members:
                row = patch_members[(owner, mname, desc)]
                prov, ev = "patch", "patch-table:%s:%s" % (row["donor"].rsplit("/", 1)[-1], row["kind"])
            elif hit is not None:
                # who declares it wins over which index happens to hold the class: a member our shim
                # already has must not be reported missing just because another artifact also ships
                # that class (that precedence once turned three present Forge members into "absent").
                prov = hit_from
                ev = "member-in-" + prov + ("" if hit == owner else ":" + hit.rsplit("/", 1)[-1])
            else:
                dm = patch_desc_only.get((owner, desc))
                if dm and all(n != mname for n, _r in dm):
                    prov, ev = "patch", "patch-desc-only:%s" % dm[0][1]["donor"].rsplit("/", 1)[-1]
                elif (mname, desc) in JDK_MEMBERS or (
                        mname in JDK_NAMES and reaches_java(combined, owner)):
                    prov, ev = "jdk", "java-lang-member"
                elif src:
                    prov, ev = "absent", "owner-%s-member-absent" % src
                else:
                    prov, ev = "absent", "owner-absent"
        if prov == "absent":
            ev += ":family=" + family(owner)
            sk = surface.get((owner, mname, desc)) or surface_by_name.get((owner, mname))
            if sk:
                ev += "+forge-surface:" + sk
            elif not resolved_key.get((kind, owner, mname, desc), False):
                prov, ev = "unresolved", ev + ":name-not-mapped"
        if prov == "corpus":
            ev += ":" + corpus_owner.get(owner, "?")
        verdicts.append((kind, owner, mname, desc, prov, art_list, count, ev))

    with open(out / "refmatrix.tsv", "w", encoding="utf-8", newline="\n") as fh:
        fh.write("kind\towner\tname\tdescriptor\tartifacts\tcount\n")
        for kind, owner, mname, desc, prov, art_list, count, _ev in sorted(
                verdicts, key=lambda v: (-v[6], v[0], v[1], v[2], v[3])):
            fh.write("\t".join((kind, owner, mname, desc, art_list, str(count))) + "\n")

    with open(out / "refmatrix-verdict.tsv", "w", encoding="utf-8", newline="\n") as fh:
        fh.write("# provider verdict per reference. Seven buckets, because the three requested ones would\n")
        fh.write("#   have to call 15k vanilla references absent and turn the root-cause list into noise:\n")
        fh.write("#   patch      registered in ForgeVanillaPatchTable (member appended to a vanilla class) - ours\n")
        fh.write("#   shim       compiled into our entry jar, read from bytes - ours\n")
        fh.write("#   vanilla    already in the vanilla 1.20.1 jar we load - base surface, NOT provided by us\n")
        fh.write("#   corpus     declared by another artifact of the same batch (fabric-api, JiJ libraries)\n")
        fh.write("#   library    shipped library jars (libs/*.jar + the 1.20.1 version profile's libraries)\n")
        fh.write("#   jdk        java.lang/java.util member reached through a JDK supertype\n")
        fh.write("#   unresolved the name could not be projected and upstream has no row: absence NOT proven\n")
        fh.write("#   absent     none of the above. This is the root-cause queue; sorted first, by artifact count.\n")
        fh.write("# evidence: <where it was found>[:family=forge|vanilla|fabric-api|...][+forge-surface:KIND]\n")
        fh.write("# tree.sha=%s corpus=%s artifacts=%d\n"
                 % (next((m.split("=", 1)[1] for m in meta if m.startswith("tree.sha=")), "unknown"),
                    corpus.name, len(artifacts)))
        fh.write("owner\tname\tdescriptor\tprovider\tartifacts\tcount\tevidence\n")
        for kind, owner, mname, desc, prov, art_list, count, ev in sorted(
                verdicts, key=lambda v: (v[4] != "absent", -v[6], v[0], v[2], v[3])):
            fh.write("\t".join((owner, mname, desc, prov, art_list, str(count), ev)) + "\n")

    by_prov = defaultdict(int)
    for v in verdicts:
        by_prov[v[4]] += 1
    meta.append("referenced=%d" % len(verdicts))
    for p in ("patch", "shim", "vanilla", "corpus", "library", "jdk", "unresolved", "absent"):
        meta.append("%s=%d" % (p, by_prov.get(p, 0)))
    meta.append("by-kind.class=%d" % sum(1 for v in verdicts if v[0] == "class"))
    meta.append("refmatrix.tsv.rows=%d" % len(verdicts))
    (out / "refmatrix-meta.txt").write_text("\n".join(sorted(meta)) + "\n", encoding="utf-8", newline="\n")

    print("referenced=%d patch=%d shim=%d absent=%d (vanilla=%d corpus=%d library=%d jdk=%d unresolved=%d)"
          % (len(verdicts), by_prov.get("patch", 0), by_prov.get("shim", 0),
             by_prov.get("absent", 0), by_prov.get("vanilla", 0), by_prov.get("corpus", 0),
             by_prov.get("library", 0), by_prov.get("jdk", 0), by_prov.get("unresolved", 0)))


if __name__ == "__main__":
    main()
