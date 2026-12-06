#!/usr/bin/env python3
"""Repack the extracted 1.20.1 corpus on this disk into probe-ready jars (B' composition).

Why this exists: the corpus on the device is a set of unpacked trees, and the probe wants jars. If the
other disk that holds the publishers' jars disappears, this is the fallback: it rebuilds a jar per
artifact from the unpacked entries **without changing a single entry byte**, and writes a groups file the
probe can eat.

Every entry is written with a fixed 1980-01-01 timestamp so two runs produce the same jar. The output
directory is new; the existing `~/.capy/work/refm-jars` tree is never touched or pruned.

Outputs:
  <out-dir>/<artifact file name>.jar       entry bytes identical to the unpacked tree
  <out-dir>/repack-meta.txt                source dirs, file list, tool, disclaimer
  <groups-file>                            "<absolute path>\t<sha256 of the jar>" per artifact

Usage:
  python tools/batchload/repack_corpus.py \
      --list handoffs/batch-Bprime.list \
      --out-dir ~/.capy/work/refm-jars-packed \
      --groups-file ~/.capy/work/m1/groups/BprimeC.txt
"""
import argparse
import hashlib
import os
import sys
import zipfile
from pathlib import Path

FIXED_TIME = (1980, 1, 1, 0, 0, 0)


def repack(src, dst):
    """Write every file under `src` into a jar at `dst`, entry bytes unchanged."""
    with zipfile.ZipFile(dst, "w", zipfile.ZIP_DEFLATED) as zf:
        for dirpath, _dirs, files in os.walk(src):
            for name in sorted(files):
                p = Path(dirpath, name)
                rel = os.path.relpath(p, src).replace(os.sep, "/")
                info = zipfile.ZipInfo(rel, FIXED_TIME)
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


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--corpus", default=str(Path.home() / ".capy" / "work" / "corpus-scan"))
    ap.add_argument("--list", default="handoffs/batch-Bprime.list",
                    help="artifact list, one 'group/name' per line (B' composition)")
    ap.add_argument("--out-dir", default=str(Path.home() / ".capy" / "work" / "refm-jars-packed"))
    ap.add_argument("--groups-file", default=str(Path.home() / ".capy" / "work" / "m1" / "groups" / "BprimeC.txt"))
    ap.add_argument("--dry-run", action="store_true")
    args = ap.parse_args()

    corpus = Path(args.corpus)
    out_dir = Path(args.out_dir)
    groups_file = Path(args.groups_file)
    listed = [l.strip() for l in Path(args.list).read_text(encoding="utf-8").splitlines() if l.strip()]
    if not listed:
        print("EMPTY_LIST %s" % args.list, file=sys.stderr)
        return 2

    rows, mapping, missing = [], [], []
    for entry in listed:
        g, name = entry.split("/", 1)
        src = corpus / g / name
        if not src.is_dir():
            missing.append(entry)
            continue
        dst = out_dir / (name + ".jar")
        if not args.dry_run:
            out_dir.mkdir(parents=True, exist_ok=True)
            repack(src, dst)
        digest = sha256(dst) if dst.is_file() else "(dry-run)"
        rows.append((str(dst.resolve()), digest))
        mapping.append("%s\t%s" % (entry, dst.name))

    if not args.dry_run:
        groups_file.parent.mkdir(parents=True, exist_ok=True)
        body = ["# repacked from %s (unpacked trees); entry bytes unchanged, timestamps fixed at 1980-01-01" % corpus,
                "# sha256 below is the repacked jar, NOT the published artifact checksum"]
        body += ["%s\t%s" % r for r in rows]
        groups_file.write_text("\n".join(body) + "\n", encoding="utf-8", newline="\n")

        meta = ["source_dir=%s" % corpus,
                "files=%d missing=%d" % (len(rows), len(missing)),
                "repack_tool=tools/batchload/repack_corpus.py (zipfile, entry bytes copied verbatim)",
                "groups_file=%s" % groups_file,
                "out_dir=%s" % out_dir,
                "note=重打包副本，sha256 与发布制品不同，不可用于校验和核对",
                ""]
        meta += ["%s\t=>\t%s" % m.split("\t") for m in mapping]
        if missing:
            meta += ["", "missing:"] + missing
        (out_dir / "repack-meta.txt").write_text("\n".join(meta) + "\n", encoding="utf-8", newline="\n")

    print("repacked=%d missing=%d out=%s groups=%s" % (len(rows), len(missing), out_dir, groups_file))
    return 0


if __name__ == "__main__":
    sys.exit(main())
