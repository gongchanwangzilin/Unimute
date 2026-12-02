#!/usr/bin/env python3
"""跨版本探针：用一张表里的符号去打另一张表，报告缺席条数与**具体符号名**。

两个方向都要打：新的打旧的、旧的打新的。只做一个方向会把「这版新增了什么」误读成「那版少了什么」，
而缺席计数在报表里长的是同一个样子。

「缺席」分三档，不许并成一个数：

* `absent`：目标表覆盖了这个包前缀，确实没有；
* `uncovered`：目标表没覆盖这个前缀（库类只收名字、或 obf 表根本没有成员行）——我们没看过，不是不存在；
* `identity`：名字两边一样，按内容寻址照样算存在（同名是 identity，不是缺席）。

用法：

    python tools/version-table/probe-cross-version.py --tables libs/version-tables \
        --from 1.21.1 --to 1.20.1 --namespace mojmap --sample 5000
"""

from __future__ import annotations

import argparse
import gzip
import json
import random
import re
import sys
from pathlib import Path

DESC_CLASS = None
ANONYMOUS = re.compile(r"\$\d+(\$|$)")


def load_table(path: Path):
    classes = {}
    members = {}
    with open(path, "r", encoding="utf-8") as handle:
        head = handle.readline().rstrip("\n")
        if head != "# version-table v1":
            raise SystemExit("%s: 表头不是 version-table v1" % path)
        for line in handle:
            if not line.strip() or line.startswith("#"):
                continue
            cells = line.rstrip("\n").split("\t")
            if len(cells) != 8:
                raise SystemExit("%s: 列数 %d != 8" % (path, len(cells)))
            kind, owner, member, descriptor, super_name, interfaces, _access, _coverage = cells
            if kind == "CLASS":
                classes[owner] = {
                    "super": None if super_name == "-" else super_name,
                    "interfaces": [] if interfaces == "-" else interfaces.split(","),
                }
            else:
                members.setdefault(owner, set()).add((kind, member, descriptor))
    return classes, members


def manifest_entries(root: Path):
    """按 (版本, 命名空间) 索引：同一版本可以有多套写法的表（1.20.1 有 mojmap 与 srg），
    只按版本做键会把后一份覆盖前一份，症状是「明明有表却说没有」。"""
    manifest = json.loads((root / "manifest.json").read_text(encoding="utf-8"))
    return {(entry["version"], entry["namespace"]): entry for entry in manifest["tables"]}


def status_of(kind, owner, member, descriptor, classes, members, covered):
    """沿 super/interfaces 找（表自己记了层级，查继承是消费方的事）。"""
    queue = [owner]
    seen = set()
    uncovered = None
    while queue:
        current = queue.pop(0)
        if current in seen:
            continue
        seen.add(current)
        facts = classes.get(current)
        if facts is None:
            # 目标表覆盖了这个前缀 → 真的没有；没覆盖 → 我们没看过（两档不许并成一个数）。
            if any(current.startswith(prefix) for prefix in covered):
                return "absent"
            uncovered = current
            continue
        if kind == "CLASS":
            return "present"
        if (kind, member, descriptor) in members.get(current, ()):
            return "present"
        parents = []
        if facts["super"]:
            parents.append(facts["super"])
        parents.extend(facts["interfaces"])
        queue.extend(parents)
    return "uncovered" if uncovered else "absent"


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tables", type=Path, default=Path("libs/version-tables"))
    parser.add_argument("--from", dest="source", required=True)
    parser.add_argument("--to", dest="target", required=True)
    parser.add_argument("--namespace", default="mojmap")
    parser.add_argument("--sample", type=int, default=5000)
    parser.add_argument("--seed", type=int, default=20261202)
    parser.add_argument("--show", type=int, default=10)
    parser.add_argument("--out", type=Path)
    args = parser.parse_args(argv)

    catalogue = manifest_entries(args.tables)
    entries = {}
    for version in (args.source, args.target):
        entry = catalogue.get((version, args.namespace))
        if entry is None:
            raise SystemExit("%s/%s 没有表" % (version, args.namespace))
        entries[version] = entry

    covered_prefixes = [entry["prefix"] for entry in entries[args.target]["coverage"]
                        if entry.get("members")]
    source_classes, source_members = load_table(args.tables / entries[args.source]["path"])
    target_classes, target_members = load_table(args.tables / entries[args.target]["path"])

    pool = []
    for owner in sorted(source_classes):
        pool.append(("CLASS", owner, "-", "-"))
    for owner in sorted(source_members):
        for kind, member, descriptor in sorted(source_members[owner]):
            pool.append((kind, owner, member, descriptor))

    rng = random.Random(args.seed)
    sample = rng.sample(pool, min(args.sample, len(pool)))
    counts = {"present": 0, "absent": 0, "uncovered": 0}
    by_kind = {"CLASS": [0, 0, 0], "METHOD": [0, 0, 0], "FIELD": [0, 0, 0]}
    absent = []
    for kind, owner, member, descriptor in sample:
        outcome = status_of(kind, owner, member, descriptor, target_classes, target_members, covered_prefixes)
        counts[outcome] += 1
        by_kind[kind][("present", "absent", "uncovered").index(outcome)] += 1
        if outcome == "absent":
            entry = {"kind": kind, "owner": owner, "member": member, "descriptor": descriptor}
            # 匿名类（`$1`、`$2`…）与合成 lambda 体在不同构建里编号本来就会变，
            # 它们缺席不说明「这个 API 没了」。两档分开数，谁也不许并进另一个。
            if ANONYMOUS.search(owner):
                entry["anonymous"] = True
            absent.append(entry)

    summary = {
        "from": args.source,
        "to": args.target,
        "namespace": args.namespace,
        "source.table": entries[args.source]["path"],
        "source.sha256": entries[args.source]["sha256"][:16],
        "target.table": entries[args.target]["path"],
        "target.sha256": entries[args.target]["sha256"][:16],
        "sample": len(sample),
        "counts": counts,
        "by.kind": {"present": {k: v[0] for k, v in by_kind.items()},
                    "absent": {k: v[1] for k, v in by_kind.items()},
                    "uncovered": {k: v[2] for k, v in by_kind.items()}},
        "absent.named": sum(1 for item in absent if not item.get("anonymous")),
        "absent.anonymous": sum(1 for item in absent if item.get("anonymous")),
        "absent.examples": [item for item in absent if not item.get("anonymous")][:args.show],
        "absent.total": len(absent),
    }
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    if args.out:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(json.dumps({**summary, "absent.symbols": absent},
                                       ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print("probe: 写了 " + str(args.out))
    return 0


if __name__ == "__main__":
    sys.exit(main())
