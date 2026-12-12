#!/usr/bin/env python3
"""Group the 1.20.1 corpus by declared mod id and emit B': one artifact per id.

Rule (Captain's call, 2026-12-06): when one mod id is declared by both a Fabric and a Forge/NeoForge
artifact, keep the Forge/NeoForge one — our patch surface is built against Forge 47.4.28. When only a
Fabric build exists, keep it. An artifact that declares several ids is kept once if it is the chosen
representative for any of them. Everything dropped is listed with the reason, never silently.

Mod ids come from the artifact's own descriptors: fabrid.mod.json `id`, and `modId` keys inside
`[[mods]]` sections of mods.toml / neoforge.mods.toml (dependency blocks are not mods — that is why the
section header is tracked instead of regex-matching every modId line).

Usage:
  python tools/batchload/dedup_corpus.py \
      --out handoffs/batchload-B-dedup.txt --list-out handoffs/batch-Bprime.list
"""
import argparse
import json
import re
import sys
from collections import defaultdict
from pathlib import Path

GROUPS = ["create", "maid", "overall", "render"]
SECTION = re.compile(r"^\s*\[\[(.+?)\]\]")
MODID = re.compile(r'^\s*modId\s*=\s*"([^"]+)"')


def mod_ids(artifact_dir):
    """[(modId, format)] declared by this artifact's own descriptors (dependencies excluded)."""
    out = []
    fabric = artifact_dir / "fabric.mod.json"
    if fabric.is_file():
        try:
            data = json.loads(fabric.read_text(encoding="utf-8", errors="replace"))
            if isinstance(data, dict) and data.get("id"):
                out.append((data["id"], "fabric"))
        except Exception:  # noqa: BLE001 - a broken descriptor is the artifact's problem, not ours
            pass
    for name, fmt in (("mods.toml", "forge"), ("neoforge.mods.toml", "neoforge")):
        p = artifact_dir / "META-INF" / name
        if not p.is_file():
            continue
        section = None
        for line in p.read_text(encoding="utf-8", errors="replace").splitlines():
            m = SECTION.match(line)
            if m:
                section = m.group(1)
                continue
            if section == "mods":  # [[dependencies."x"]] must not count as a mod
                m = MODID.match(line)
                if m:
                    out.append((m.group(1), fmt))
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--corpus", default=str(Path.home() / ".capy" / "work" / "corpus-scan"))
    ap.add_argument("--out", default="handoffs/batchload-B-dedup.txt")
    ap.add_argument("--list-out", default="handoffs/batch-Bprime.list")
    args = ap.parse_args()

    corpus = Path(args.corpus)
    artifacts = []
    for g in GROUPS:
        gd = corpus / g
        if not gd.is_dir():
            print("WARN missing group %s" % g, file=sys.stderr)
            continue
        for d in sorted(p for p in gd.iterdir() if p.is_dir()):
            artifacts.append((g, d.name, d))

    ids_of, by_id = {}, defaultdict(list)
    no_id = []
    for g, name, path in artifacts:
        ids = mod_ids(path)
        ids_of[(g, name)] = ids
        if not ids:
            no_id.append((g, name))
            continue
        for mod, fmt in ids:
            by_id[mod].append((g, name, fmt))

    chosen = {}   # id -> (g, name, fmt)
    for mod, variants in by_id.items():
        order = {"forge": 0, "neoforge": 1, "fabric": 2}
        chosen[mod] = sorted(variants, key=lambda v: (order.get(v[2], 3), v[1]))[0]

    keep, dropped = [], []
    for key, ids in sorted(ids_of.items()):
        if not ids:
            continue
        wins = [m for m, _f in ids if chosen[m][:2] == key]
        if wins:
            keep.append((key[0], key[1], chosen[wins[0]][2], sorted({m for m, _f in ids})))
        else:
            owners = sorted({"%s/%s" % chosen[m][:2] for m, _f in ids})
            dropped.append((key[0], key[1], sorted({m for m, _f in ids}), owners))

    lines = [
        "# B' = the 1.20.1 corpus deduplicated by declared mod id (one artifact per id).",
        "# rule: keep the Forge/NeoForge build when one id has several, because our patch surface is",
        "#       built on Forge 47.4.28; if only a Fabric build exists, keep it. Nothing is dropped",
        "#       silently: every drop is listed with the id and the artifact that owns that id.",
        "# ids come from the artifact bytes: fabric.mod.json `id` and modId inside [[mods]] of",
        "# mods.toml / neoforge.mods.toml (dependency blocks are excluded by section tracking).",
        "# generator: tools/batchload/dedup_corpus.py",
        "kept=%d dropped=%d ids=%d artifacts_in=%d" % (len(keep), len(dropped), len(chosen), len(artifacts)),
        "",
        "## B' group",
    ]
    for g, name, fmt, ids in keep:
        lines.append("%s/%s\t%s\tids=%s" % (g, name, fmt, ",".join(ids)))
    if dropped:
        lines.append("")
        lines.append("## dropped (artifact / its ids / which artifact owns those ids)")
        for g, name, ids, owners in dropped:
            lines.append("%s/%s\tids=%s\towner=%s\t原因=同 id 已有 Forge/NeoForge 版，本件为另一族构建"
                         % (g, name, ",".join(ids), ",".join(owners)))
    if no_id:
        lines.append("")
        lines.append("## no descriptor (not a mod, kept out of B')")
        for g, name in no_id:
            lines.append("%s/%s" % (g, name))
    Path(args.out).write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
    Path(args.list_out).write_text("\n".join("%s/%s" % (g, n) for g, n, _f, _i in keep) + "\n",
                                   encoding="utf-8", newline="\n")
    print("kept=%d dropped=%d ids=%d artifacts_in=%d" % (len(keep), len(dropped), len(chosen), len(artifacts)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
