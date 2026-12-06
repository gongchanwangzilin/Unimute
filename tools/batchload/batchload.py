#!/usr/bin/env python3
"""Batch load without launching the game: conversion + preflight + patch/shim plan only.

Runs the real entry point (`dev.unimute.host.LoaderMain`) without `--run`, so nothing is class-loaded,
no entrypoint fires, no world is created. One invocation per group; the loader prints one line per
artifact (`PASS` / `REFUSED <file> code=…` / `artifact … gaps=… refused=…`), which is what this tool
turns into `handoffs/batchload-<group>.txt`.

The corpus on this device is stored as extracted trees (its original jars were unpacked), so each
artifact is repacked byte-for-byte per entry into a cache jar before the run. That is disclosed in the
output header: the repacked jar's sha256 is not the manifest sha256 of the published artifact.

Usage:
  python tools/batchload/batchload.py --group A
  python tools/batchload/batchload.py --group B
"""
import argparse
import hashlib
import os
import subprocess
import sys
import zipfile
from collections import Counter
from pathlib import Path

GROUPS = {
    "A": ["maid"],
    "B": ["create", "maid", "overall", "render"],
}


def repack(src, dst):
    """Repack an extracted tree into a jar, entry bytes unchanged.

    Fixed entry timestamps: some corpus files carry an epoch mtime that zipfile refuses (pre-1980),
    and a fixed stamp also keeps the repacked jar byte-identical across runs.
    """
    dst.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(dst, "w", zipfile.ZIP_DEFLATED) as zf:
        for dirpath, _dirs, files in os.walk(src):
            for name in sorted(files):
                p = Path(dirpath, name)
                info = zipfile.ZipInfo(os.path.relpath(p, src).replace(os.sep, "/"), (1980, 1, 1, 0, 0, 0))
                info.compress_type = zipfile.ZIP_DEFLATED
                info.external_attr = 0o644 << 16
                zf.writestr(info, p.read_bytes())
    return dst


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def collect(corpus, groups):
    out = []
    for g in groups:
        gd = corpus / g
        if not gd.is_dir():
            print("WARN missing corpus group %s" % g, file=sys.stderr)
            continue
        for d in sorted(p for p in gd.iterdir() if p.is_dir()):
            out.append((g, d.name, d))
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--group", choices=sorted(GROUPS) + ["Bprime"],
                    help="A = maid (3), B = all 45, Bprime = the deduplicated release combination")
    ap.add_argument("--list", default=str(Path("handoffs") / "batch-Bprime.list"),
                    help="artifact list for --group Bprime, one 'group/name' per line")
    ap.add_argument("--repo", default=".")
    ap.add_argument("--corpus", default=str(Path.home() / ".capy" / "work" / "corpus-scan"))
    ap.add_argument("--jars", default=str(Path.home() / ".capy" / "work" / "refm-jars"))
    ap.add_argument("--dist", default=str(Path.home() / ".capy" / "work" / "dist-out" / "4647b884"))
    ap.add_argument("--host-jar", default="D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.jar")
    ap.add_argument("--library-root", default="D:/Minecraft/meta/libraries")
    ap.add_argument("--version-json", default=None)
    ap.add_argument("--java", default="D:/Minecraft/meta/java_versions/"
                                       "mojang-java-runtime-epsilon-windows-x64-b374544c680d/bin/java.exe")
    ap.add_argument("--out", default=None)
    ap.add_argument("--timeout", type=int, default=1800)
    args = ap.parse_args()

    repo = Path(args.repo).resolve()
    outdir = Path(args.out) if args.out else repo / "handoffs"
    outdir.mkdir(parents=True, exist_ok=True)
    corpus = Path(args.corpus)
    dist = Path(args.dist)
    jars_root = Path(args.jars)

    if args.group is None:
        ap.error("one of --group is required")
    if args.group == "Bprime":
        listed = [l.strip() for l in Path(args.list).read_text(encoding="utf-8").splitlines() if l.strip()]
        artifacts = []
        for entry in listed:
            g, name = entry.split("/", 1)
            path = corpus / g / name
            if not path.is_dir():
                print("WARN listed artifact missing: %s" % entry, file=sys.stderr)
                continue
            artifacts.append((g, name, path))
    else:
        artifacts = collect(corpus, GROUPS[args.group])
    if not artifacts:
        print("no artifacts for group %s" % args.group, file=sys.stderr)
        return 2

    jars = []
    for g, name, src in artifacts:
        dst = jars_root / name / (name + ".jar")
        if not dst.is_file() or dst.stat().st_size < 1024:
            repack(src, dst)
        jars.append(dst)

    classpath = [dist / line.strip() for line in (dist / "classpath.txt").read_text(encoding="utf-8").splitlines()
                 if line.strip()]
    mappings = dist / "official-mojmap-intermediary-d725f882.tiny"
    version_json = Path(args.version_json) if args.version_json else repo / "libs" / "version-json" / "1.20.1-47.4.28.json"
    dump = Path.home() / ".capy" / "work" / ("batchload-%s-unmapped.tsv" % args.group)

    cmd = [args.java, "-Xmx1200m", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8",
           "-Dstderr.encoding=UTF-8", "-cp", ";".join(str(p) for p in classpath),
           "dev.unimute.host.LoaderMain",
           "--version-json", str(version_json),
           "--libraries", args.library_root,
           "--mappings", str(mappings),
           "--dump-unmapped", str(dump),
           args.host_jar] + [str(j) for j in jars]

    proc = subprocess.run(cmd, capture_output=True, timeout=args.timeout)
    stdout = proc.stdout.decode("utf-8", "replace")
    stderr = proc.stderr.decode("utf-8", "replace")

    refused_code = {}
    refused_detail = {}
    outcome = {}
    gaps = {}
    for line in stdout.splitlines():
        if line.startswith("REFUSED ") and " code=" in line:
            parts = line.split()
            file = parts[1]
            code = next((p[5:] for p in parts if p.startswith("code=")), "?")
            refused_code.setdefault(file, code)
            detail = line.split("detail=", 1)[1] if "detail=" in line else ""
            refused_detail.setdefault(file, detail)
        elif line.startswith("PASS "):
            file = line.split()[1]
            outcome[file] = "PASS"
        elif line.startswith("artifact mod="):
            fields = dict(p.split("=", 1) for p in line.split() if "=" in p)
            file = fields.get("file", "?")
            gaps[file] = int(fields.get("gaps", "0"))
            if int(fields.get("refused", "0")) > 0:
                outcome[file] = "REFUSED"

    unmapped = Counter()
    if dump.is_file():
        for line in dump.read_text(encoding="utf-8", errors="replace").splitlines():
            cols = line.split("\t")
            if len(cols) >= 2:
                unmapped[cols[1]] += 1

    rows = []
    for g, name, _src in artifacts:
        file = name + ".jar"
        verdict = outcome.get(file, "NO-VERDICT")
        if verdict == "PASS" and gaps.get(file, 0) > 0:
            verdict = "PARTIAL"
        code = refused_code.get(file, "-")
        rows.append((name, verdict, code, gaps.get(file, 0), unmapped.get(name, unmapped.get(file, 0))))

    counts = Counter(r[1] for r in rows)
    codes = Counter(r[2] for r in rows if r[2] != "-")
    coverage = [l for l in stdout.splitlines() if l.startswith("host-index coverage=")]

    lines = []
    lines.append("# batchload group=%s (LoaderMain, no --run: no game, no world, no entrypoint)" % args.group)
    lines.append("# artifacts=%d loader.jar=%s build.sha=%s" % (len(rows), sha256(dist / "unimute-loader.jar")[:16],
                                                               _build_sha(dist)))
    lines.append("# host.jar=%s" % Path(args.host_jar).name)
    lines.append("# mappings=%s sha256=%s" % (mappings.name, sha256(mappings)[:16]))
    lines.append("# corpus=%s (extracted trees, repacked per entry; jar sha256 != published artifact sha256)"
                 % corpus.name)
    for line in coverage:
        lines.append("# " + line)
    if stderr.strip():
        first = stderr.strip().splitlines()[0]
        lines.append("# stderr.first=%s" % first[:300])
    lines.append("# exit=%d" % proc.returncode)
    for name, verdict, code, gap, unm in rows:
        lines.append("artifact=%s verdict=%s refusal=%s unmapped=%d gaps=%d" % (name, verdict, code, unm, gap))
        detail = refused_detail.get(name + ".jar", "")
        if detail:
            lines.append("#   detail: " + " ".join(detail.split())[:400])
    top = " ".join("%s:%d" % (c, n) for c, n in codes.most_common(10)) or "-"
    lines.append("batch group=%s artifacts=%d pass=%d refused=%d partial=%d topcodes=%s"
                 % (args.group, len(rows), counts.get("PASS", 0), counts.get("REFUSED", 0),
                    counts.get("PARTIAL", 0), top))
    text = "\n".join(lines) + "\n"
    target = outdir / ("batchload-%s.txt" % args.group)
    target.write_text(text, encoding="utf-8", newline="\n")
    print(text.strip().splitlines()[-1])
    return 0


def _build_sha(dist):
    try:
        with zipfile.ZipFile(dist / "unimute-loader.jar") as zf:
            props = zf.read("unimute-build.properties").decode("utf-8", "replace")
        for line in props.splitlines():
            if line.startswith("sha="):
                return line[4:].strip()
    except Exception:  # noqa: BLE001
        pass
    return "?"


if __name__ == "__main__":
    sys.exit(main())
