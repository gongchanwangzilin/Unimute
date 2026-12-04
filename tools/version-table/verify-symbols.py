#!/usr/bin/env python3
"""用真实客户端 jar 的字节核对一张 `version-table v1`：抽 100 个符号，逐个查存在性与描述符。

这不是再跑一遍生成器：它从 jar 的常量池/字段表/方法表重新读出「这个类声明了什么」，
用官方映射换成表里的命名空间，然后拿**表里写的**（名字 + 描述符）去比对。表里若有一条凭空造出来的名字，
在这里就是 absent——生成器的自述不能替代这一关。

三件事逐条数，不合并：

1. 类存在吗（以及表里的 super/interfaces 与字节里映射过来的是否一致）；
2. 成员存在吗——**沿表自己的 super/interfaces 链**解析，声明在祖先上也合法（表的成员名本来就向上传播）；
3. 描述符里引用的 `net/minecraft/`、`com/mojang/` 类型在 jar 里都存在吗（描述符换错命名空间会在这里露出来）。

退出码：`0` 表示 0 条 absent；`1` 表示有缺席（表与字节不符）；`2` 表示抽样/输入本身有问题。
"""

from __future__ import annotations

import argparse
import gzip
import importlib.util
import json
import random
import re
import sys
import zipfile
from pathlib import Path

DESC_CLASS = re.compile(r"L([^;<>]+);")
DETAIL_KINDS = ("CLASS", "METHOD", "FIELD")


def load_generator():
    here = Path(__file__).resolve().parent
    spec = importlib.util.spec_from_file_location("version_table_gen", here / "gen.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def jar_facts(gen, jar_path: str, classmap, methodmap, fieldmap):
    """把 jar 读成表的目标命名空间：每个类自己声明了哪些成员、父类型是谁。"""
    declared = {}
    supers = {}
    classes = set()
    with zipfile.ZipFile(jar_path) as archive:
        for entry in archive.namelist():
            if not entry.endswith(".class") or entry.startswith("META-INF/"):
                continue
            facts = gen.read_class(archive.read(entry))
            owner = classmap.get(facts["name"], facts["name"])
            classes.add(owner)
            members = set()
            for name, descriptor, _access in facts["fields"]:
                members.add(("FIELD", fieldmap.get((facts["name"], name, descriptor), name),
                             gen.remap_desc(descriptor, classmap)))
            for name, descriptor, _access in facts["methods"]:
                members.add(("METHOD", methodmap.get((facts["name"], name, descriptor), name),
                             gen.remap_desc(descriptor, classmap)))
            declared[owner] = members
            super_name = facts["super"]
            parents = []
            if super_name:
                parents.append(classmap.get(super_name, super_name))
            parents.extend(classmap.get(entry, entry) for entry in facts["interfaces"])
            supers[owner] = parents
    return declared, supers, classes


def resolve_member(owner, kind, name, descriptor, declared, supers):
    """沿 super/interfaces 解析，入口是 owner 自己。返回 (结局, 声明者或原因)。

    链走到 jar 之外（JDK、库）就停下并记下那一格：在那之后「没找到」只能说明「jar 里没有」，
    不能说明「不存在」——所以这一档单独记 `not-in-jar`，不并进 `absent`。
    """
    queue = [owner]
    seen = set()
    outside = []
    while queue:
        current = queue.pop(0)
        if current in seen:
            continue
        seen.add(current)
        if current not in declared:
            outside.append(current)
            continue
        if (kind, name, descriptor) in declared[current]:
            return ("present" if current == owner else "present-via-ancestor"), current
        queue.extend(supers.get(current, ()))
    if outside:
        return "not-in-jar", outside[0]
    return "absent", owner


def read_table(gen, path: Path):
    rows = []
    with open(path, "r", encoding="utf-8") as fh:
        head = fh.readline().rstrip("\n")
        if head != "# version-table v1":
            raise SystemExit("%s: 表头不是 version-table v1" % path)
        for line in fh:
            if not line.strip() or line.startswith("#"):
                continue
            cells = line.rstrip("\n").split("\t")
            if len(cells) != 8:
                raise SystemExit("%s: 列数 %d != 8：%r" % (path, len(cells), line))
            rows.append(tuple(cells))
    return rows


def descriptor_class_refs(descriptor: str):
    return DESC_CLASS.findall(descriptor)


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description="用真实客户端 jar 核对符号表抽样")
    parser.add_argument("--table", required=True, type=Path)
    parser.add_argument("--jar", required=True)
    parser.add_argument("--mapping", help="映射表；省略即 identity（该版本发布的是官方名）")
    parser.add_argument("--sample", type=int, default=100)
    parser.add_argument("--seed", type=int, default=20261202)
    parser.add_argument("--mutation-check", action="store_true",
                        help="变异对照：把样本里的第一条改名后重跑，必须查不到——否则这套判据是谁都会过的空转")
    parser.add_argument("--out", type=Path, help="逐条结果写入这个 tsv（可选）")
    args = parser.parse_args(argv)

    gen = load_generator()
    classmap, methodmap, fieldmap = gen.read_mapping(args.mapping) if args.mapping else ({}, {}, {})
    declared, supers, classes = jar_facts(gen, args.jar, classmap, methodmap, fieldmap)
    rows = read_table(gen, args.table)

    table_classes = {row[1] for row in rows if row[0] == "CLASS"}
    by_kind = {kind: [row for row in rows if row[0] == kind] for kind in DETAIL_KINDS}
    # 只抽 jar 里真有的类（库类那一档在 jar 外，核不了存在性，也不该占抽样名额）。
    by_kind["CLASS"] = [row for row in by_kind["CLASS"] if row[1] in classes]
    for kind in ("METHOD", "FIELD"):
        by_kind[kind] = [row for row in by_kind[kind] if row[1] in declared]

    total = sum(len(values) for values in by_kind.values())
    if total < args.sample:
        raise SystemExit("可抽样符号只有 %d 条，少于 %d" % (total, args.sample))

    quota = {"CLASS": 0, "METHOD": 0, "FIELD": 0}
    for index, kind in enumerate(("CLASS", "METHOD", "FIELD")):
        quota[kind] = args.sample // 3 + (1 if index < args.sample % 3 else 0)
    # 某一档不够时把名额让给另外两档，最终仍然恰好 sample 条。
    shortage = 0
    for kind in DETAIL_KINDS:
        available = len(by_kind[kind])
        if quota[kind] > available:
            shortage += quota[kind] - available
            quota[kind] = available
    for kind in DETAIL_KINDS:
        if shortage <= 0:
            break
        room = len(by_kind[kind]) - quota[kind]
        take = min(room, shortage)
        quota[kind] += take
        shortage -= take
    if shortage > 0:
        raise SystemExit("样本不足，差 %d 条" % shortage)

    rng = random.Random(args.seed)
    sample = []
    for kind in DETAIL_KINDS:
        sample.extend(rng.sample(by_kind[kind], quota[kind]))

    def evaluate(items):
        counts = {"present": 0, "present-via-ancestor": 0, "absent": 0, "not-in-jar": 0}
        descriptor_refs = {"checked": 0, "missing": 0}
        supers_mismatch = 0
        details = []
        for kind, owner, member, descriptor, super_name, interfaces, _access, _coverage in items:
            if kind == "CLASS":
                outcome = "present" if owner in classes else "absent"
                parents = list(supers.get(owner, ()))
                expected = [] if super_name == "-" else [super_name]
                expected += [] if interfaces == "-" else interfaces.split(",")
                consistent = sorted(parents) == sorted(expected)
                if not consistent:
                    supers_mismatch += 1
                note = "super/interfaces=" + ("match" if consistent else "MISMATCH")
            else:
                outcome, where = resolve_member(owner, kind, member, descriptor, declared, supers)
                note = where
                for reference in descriptor_class_refs(descriptor):
                    if reference.startswith(("net/minecraft/", "com/mojang/")):
                        descriptor_refs["checked"] += 1
                        # 库类型（brigadier、datafixerupper）不在客户端 jar 里，表按 names-only 收了它们的名字；
                        # 描述符引用能落在「jar ∪ 表的类集合」任意一侧就算解析到。
                        if reference not in classes and reference not in table_classes:
                            descriptor_refs["missing"] += 1
                            note += " missing-type:" + reference
            counts[outcome] += 1
            details.append((kind, owner, member, descriptor, outcome, note))
        return counts, descriptor_refs, supers_mismatch, details

    counts, descriptor_refs, supers_mismatch, details = evaluate(sample)

    if args.out:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        with open(args.out, "w", encoding="utf-8", newline="\n") as fh:
            fh.write("kind\towner\tmember\tdescriptor\toutcome\tnote\n")
            for row in details:
                fh.write("\t".join(row) + "\n")

    summary = {
        "table": str(args.table),
        "jar": Path(args.jar).name,
        "mapping": Path(args.mapping).name if args.mapping else "identity",
        "sample": len(sample),
        "quota": quota,
        "seed": args.seed,
        "counts": counts,
        "descriptor.type.refs": descriptor_refs,
        "super.interfaces.mismatch": supers_mismatch,
    }

    mutated = None
    if args.mutation_check:
        # 变异对照：把样本里的第一条改名后必须**查不到**。只验「都对得上」等于没验——
        # 一条永远返回 present 的判据在这里也会报 100/100。
        kind, owner, member, descriptor, super_name, interfaces, access, coverage = sample[0]
        if kind == "CLASS":
            mutated = ("CLASS", owner + "__mutation_control", member, descriptor,
                       super_name, interfaces, access, coverage)
        else:
            mutated = (kind, owner, member + "__mutation_control", descriptor,
                       super_name, interfaces, access, coverage)
        mutated_counts, _, _, _ = evaluate([mutated])
        summary["mutation"] = {
            "kind": kind,
            "from": owner if kind == "CLASS" else member,
            "to": owner + "__mutation_control" if kind == "CLASS" else member + "__mutation_control",
            "counts": mutated_counts,
            "detected": mutated_counts["absent"] + mutated_counts["not-in-jar"] >= 1,
        }

    print(json.dumps(summary, ensure_ascii=False))
    if counts["absent"] or counts["not-in-jar"] or supers_mismatch or descriptor_refs["missing"]:
        return 1
    if args.mutation_check and not summary["mutation"]["detected"]:
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
