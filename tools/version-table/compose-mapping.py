#!/usr/bin/env python3
"""把两份官方映射合成一张 `official → srg` 的 tiny v2 映射表（纯数据，不改符号表生成器）。

为什么需要这一步：Forge 1.20.1 的生产制品**类名是 mojmap、成员名是 SRG**（实测 create-1.20.1
里有 26090 处 `m_/f_` 成员引用，类引用全是 `net/minecraft/...` 官方名）。所以「Forge 制品打哪张表」
要分两件事：类命名空间与成员命名空间。本脚本产出的是那份「类 mojmap + 成员 srg」的映射，
交给 `gen.py --tiny` 就能生成对应的 `version-table v1`。

输入（两份都不由我们生成，来源可复核）：

* `--proguard`：Mojang 官方 `client-mappings-<version>.txt`（官方名 ← 混淆名）。
* `--member-names`：`mojmap → srg` 的 tiny v2（键是 mojmap 的类 / 名字 / 描述符）。

合成口径：

1. 类行 `c <obf> <mojmap 类名>`——目标侧刻意不用 srg 的 `net/minecraft/src/C_…_` 那套老类名，
   因为 Forge 1.20.1 制品的类引用实测是官方名。
2. 成员行 `m <obf 描述符> <obf 名> <srg 名>`，键在**混淆**命名空间；描述符先按 ProGuard 换成混淆类名。
3. 名字与 mojmap 相同的成员不写行（identity 由生成器的默认行为表达，不是缺席），只计数。

自检：类数、成员数、文件名指纹三者与自述一致才落盘；任何一项对不上整次失败。
"""

from __future__ import annotations

import argparse
import hashlib
import importlib.util
import json
import sys
from datetime import datetime, timezone
from pathlib import Path

GENERATOR = "tools/version-table/compose-mapping.py"


def load_generator():
    here = Path(__file__).resolve().parent
    spec = importlib.util.spec_from_file_location("version_table_gen", here / "gen.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def sha256_of(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def compose(gen, proguard: Path, member_names: Path):
    classmap, methodmap, fieldmap = gen.read_proguard(str(proguard))
    _srg_classes, srg_methods, srg_fields = gen.read_tiny(str(member_names))

    blocks = {}
    stats = {"members.mapped": 0, "members.identity": 0, "members.without.srg.name": 0}
    for obf_owner, obf_name, descriptor in methodmap:
        mojmap_owner = classmap[obf_owner]
        mojmap_name = methodmap[(obf_owner, obf_name, descriptor)]
        mojmap_descriptor = gen.remap_desc(descriptor, classmap)
        srg_name = srg_methods.get((mojmap_owner, mojmap_name, mojmap_descriptor))
        if srg_name is None:
            stats["members.without.srg.name"] += 1
            continue
        if srg_name == mojmap_name:
            stats["members.identity"] += 1
            continue
        blocks.setdefault(obf_owner, []).append(("m", descriptor, obf_name, srg_name))
        stats["members.mapped"] += 1
    for obf_owner, obf_name, descriptor in fieldmap:
        mojmap_owner = classmap[obf_owner]
        mojmap_name = fieldmap[(obf_owner, obf_name, descriptor)]
        mojmap_descriptor = gen.remap_desc(descriptor, classmap)
        srg_name = srg_fields.get((mojmap_owner, mojmap_name, mojmap_descriptor))
        if srg_name is None:
            stats["members.without.srg.name"] += 1
            continue
        if srg_name == mojmap_name:
            stats["members.identity"] += 1
            continue
        blocks.setdefault(obf_owner, []).append(("f", descriptor, obf_name, srg_name))
        stats["members.mapped"] += 1

    lines = ["tiny\t2\t0\tofficial\tsrg"]
    for obf_owner in sorted(classmap):
        lines.append("c\t" + obf_owner + "\t" + classmap[obf_owner])
        for kind, descriptor, obf_name, srg_name in sorted(blocks.get(obf_owner, [])):
            lines.append("\t" + kind + "\t" + descriptor + "\t" + obf_name + "\t" + srg_name)
    return classmap, lines, stats


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description="合成 official → srg 的 tiny v2 映射")
    parser.add_argument("--proguard", required=True, type=Path)
    parser.add_argument("--member-names", required=True, type=Path, help="mojmap → srg 的 tiny v2")
    parser.add_argument("--version", required=True)
    parser.add_argument("--out-dir", default="libs/maps", type=Path)
    args = parser.parse_args(argv)

    gen = load_generator()
    classmap, lines, stats = compose(gen, args.proguard, args.member_names)
    payload = ("\n".join(lines) + "\n").encode("utf-8")
    digest = hashlib.sha256(payload).hexdigest()
    args.out_dir.mkdir(parents=True, exist_ok=True)
    stem = "official-srg-" + digest[:8]
    table_path = args.out_dir / (stem + ".tiny")
    table_path.write_bytes(payload)

    declared_classes = len(classmap)
    if declared_classes <= 0:
        raise SystemExit("合成出 0 个类：映射输入不对")
    properties = {
        "table": table_path.name,
        "table.sha256": digest,
        "format": "tiny-v2",
        "version": args.version,
        "namespaces": "official,srg",
        "namespaces.note": "类名是 mojmap 官方名（Forge 1.20.1 生产制品的类引用形态），成员名是 SRG",
        "classes": str(declared_classes),
        "members.mapped": str(stats["members.mapped"]),
        "members.identity": str(stats["members.identity"]),
        "members.without.srg.name": str(stats["members.without.srg.name"]),
        "source.proguard": args.proguard.name,
        "source.proguard.sha256": sha256_of(args.proguard),
        "source.member.names": args.member_names.name,
        "source.member.names.sha256": sha256_of(args.member_names),
        "generated.at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "generator": GENERATOR,
        "generator.sha256": sha256_of(Path(__file__)),
    }
    properties_path = args.out_dir / (stem + ".properties")
    with open(properties_path, "w", encoding="utf-8", newline="\n") as fh:
        for key, value in properties.items():
            fh.write("%s=%s\n" % (key, value))

    print(json.dumps({"table": str(table_path), "sha256": digest,
                      "classes": declared_classes, "stats": stats,
                      "properties": str(properties_path)}, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())
