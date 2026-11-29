#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""Library gap audit: does the profile we actually launch leave anything off the classpath?

Three questions, answered from the raw version json + the libraries directory only
(no JVM, no launch):

  1. declared / kept-for-windows / present-on-disk counts, and every entry that is
     missing on disk, split by *why* it is missing (rules deny us, installer-only,
     or genuinely absent);
  2. duplicates by full coordinate;
  3. with --corpus: which java packages do real mod jars reference that are neither
     on our classpath nor covered by our own shim packages.

Usage:
  python scripts/libs-audit.py --profile <version.json> --libraries <dir> [--base <parent.json>]
                               [--corpus <dir-with-mod-jars>]

Every path must be a native Windows path when run on Windows (cygpath -w).
Output is ASCII only: a GBK console mangles UTF-8, and a mangled audit reads as
"nothing found" (the zero-result trap this project already paid for twice).
"""
import argparse
import collections
import json
import os
import re
import zipfile

SHIMMED = ("net/minecraftforge/", "net/neoforged/", "net/fabricmc/",
           "org/spongepowered/", "org/apache/logging/")


def load(path):
    with open(path, encoding="utf-8") as handle:
        return json.load(handle)


def rules_allow(rules, os_name="windows", arch="x86_64", features=None):
    features = features or {}
    if not rules:
        return True
    allowed = False
    for rule in rules:
        spec = rule.get("os") or {}
        hit = True
        if "name" in spec and spec["name"] != os_name:
            hit = False
        if "arch" in spec and spec["arch"] != arch:
            hit = False
        for value in (rule.get("features") or {}).values():
            if value is not None:
                hit = False
        if hit:
            allowed = rule.get("action") == "allow"
    return allowed


def maven_path(coordinate):
    body = coordinate
    ext = "jar"
    if "@" in body:
        body, ext = body.split("@", 1)
    parts = body.split(":")
    if len(parts) < 3:
        return ""
    group, artifact, version = parts[0], parts[1], parts[2]
    classifier = ("-" + parts[3]) if len(parts) > 3 else ""
    return group.replace(".", "/") + "/" + artifact + "/" + version + "/" + \
        artifact + "-" + version + classifier + "." + ext


def relative_path(library):
    artifact = (library.get("downloads") or {}).get("artifact") or {}
    return artifact.get("path") or maven_path(library.get("name", ""))


def locate(libraries_root, relative):
    if not relative:
        return None
    path = os.path.join(libraries_root, relative.replace("/", os.sep))
    return path if os.path.isfile(path) else None


def packages_of(jar):
    found = set()
    with zipfile.ZipFile(jar) as archive:
        for entry in archive.namelist():
            if entry.endswith(".class") and "/" in entry:
                parts = entry.split("/")
                if parts[0] != "META-INF":
                    found.add("/".join(parts[:2]) + "/")
    return found


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--profile", required=True, help="version json we launch")
    parser.add_argument("--base", help="parent json the alias inherits from")
    parser.add_argument("--libraries", required=True, help="libraries directory")
    parser.add_argument("--corpus", help="directory tree holding real mod jars")
    args = parser.parse_args()

    profile = load(args.profile).get("libraries", [])
    print("profile        =", args.profile)
    print("declared       =", len(profile))

    kept, denied, installer, missing = [], [], [], []
    for library in profile:
        name = library.get("name", "")
        relative = relative_path(library)
        declared_flag = library.get("include_in_classpath", True)
        in_classpath = declared_flag is not False and str(declared_flag).lower() != "false"
        allowed = rules_allow(library.get("rules") or [])
        disk = locate(args.libraries, relative)
        if not in_classpath:
            installer.append((name, relative, "include_in_classpath=false"))
        elif not allowed:
            denied.append((name, relative, "rules deny " + json.dumps(library.get("rules") or [])))
        elif not disk:
            missing.append((name, relative, "kept for windows, file absent"))
        else:
            kept.append((name, relative))

    print("kept on windows =", len(kept), " all present on disk =", all(
        locate(args.libraries, relative) for _, relative in kept))
    print("rules deny      =", len(denied))
    print("installer only  =", len(installer))
    print("missing on disk =", len(missing))
    duplicates = [name for name, count in collections.Counter(
        library.get("name", "") for library in profile).items() if count > 1]
    print("duplicates      =", duplicates or "(none)")

    print("\n-- A. rules deny this platform (expected: other OS natives)")
    for name, relative, why in denied:
        print("  %-72s %s" % (name, why))

    print("\n-- B. installer-only entries (never runtime libraries)")
    for name, relative, why in installer:
        print("  %-72s %s" % (name, why))

    print("\n-- C. in classpath but file absent (a real gap)")
    for name, relative, why in missing:
        print("  %-72s %s" % (name, relative))
    if not missing:
        print("  (none)")

    if not args.base:
        return

    base = load(args.base).get("libraries", [])
    base_names = {library.get("name", "") for library in base}
    on_base = set()
    for library in base:
        if str(library.get("include_in_classpath", "true")) == "false":
            continue
        if not rules_allow(library.get("rules") or []):
            continue
        jar = locate(args.libraries, relative_path(library))
        if jar and jar.endswith(".jar"):
            try:
                on_base |= packages_of(jar)
            except zipfile.BadZipFile:
                pass
    print("\nbase classpath packages =", len(on_base))

    only_in_profile = collections.defaultdict(set)
    for library in profile:
        name = library.get("name", "")
        if name in base_names:
            continue
        declared_flag = library.get("include_in_classpath", True)
        if declared_flag is False or str(declared_flag).lower() == "false":
            continue
        if not rules_allow(library.get("rules") or []):
            continue
        jar = locate(args.libraries, relative_path(library))
        if not jar or not jar.endswith(".jar"):
            continue
        try:
            for package in packages_of(jar):
                if package not in on_base and not package.startswith(SHIMMED):
                    only_in_profile[package].add(name)
        except zipfile.BadZipFile:
            pass
    print("packages reachable only through profile-only jars =", len(only_in_profile))

    if not args.corpus:
        for package in sorted(only_in_profile):
            print("   %-42s %s" % (package, ", ".join(sorted(only_in_profile[package]))))
        return

    mods = []
    for root, _, files in os.walk(args.corpus):
        for name in sorted(files):
            if name.endswith(".jar"):
                mods.append(os.path.join(root, name))
    print("corpus jars =", len(mods))

    hits = collections.defaultdict(list)
    names = re.compile(rb"[A-Za-z0-9_$/]+")
    for path in mods:
        try:
            with zipfile.ZipFile(path) as archive:
                blobs = []
                for entry in archive.namelist():
                    if entry.endswith((".class", ".json", ".toml", ".txt", ".properties")):
                        blobs.append(archive.read(entry))
                joined = b"\x00".join(blobs)
        except zipfile.BadZipFile:
            continue
        for package in only_in_profile:
            count = joined.count(package.encode())
            if count:
                hits[package].append((os.path.basename(path), count))

    print("\n-- D. real mods referencing packages we do NOT have on the classpath")
    for package in sorted(hits, key=lambda key: -len(hits[key])):
        print("  %-40s mods=%2d refs=%5d from=%s" % (
            package, len(hits[package]), sum(count for _, count in hits[package]),
            ", ".join(sorted(only_in_profile[package]))[:90]))
    if not hits:
        print("  (none)")

    print("\n-- E. exact class names referenced (top packages)")
    wanted = sorted(hits, key=lambda key: -len(hits[key]))[:6]
    for package in wanted:
        found = collections.defaultdict(set)
        for path in mods:
            try:
                with zipfile.ZipFile(path) as archive:
                    for entry in archive.namelist():
                        if not entry.endswith(".class"):
                            continue
                        data = archive.read(entry)
                        start = data.find(package.encode())
                        while start >= 0:
                            match = names.match(data, start)
                            if match:
                                found[match.group(0).decode("utf-8", "replace")].add(
                                    os.path.basename(path))
                            start = data.find(package.encode(), start + 1)
            except zipfile.BadZipFile:
                continue
        print("  ==", package, "distinct names =", len(found))
        for name in sorted(found, key=lambda key: -len(found[key]))[:10]:
            print("     %-62s %d mods" % (name, len(found[name])))


if __name__ == "__main__":
    main()
