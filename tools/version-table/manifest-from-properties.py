#!/usr/bin/env python3
"""把 `libs/version-tables/*.properties` + `*.tsv` 组装成本判定消费的 `manifest.json`。

那批表（mojmap / srg）已经是 `version-table v1` 的行格式，只是自述写在 `.properties` 里而不是
manifest.json。所以这里只做**拼装**，不翻译数据：

* 每个 `.properties` 一行一条自述，`coverage` / `hierarchy` / `source.*` 原样搬进 manifest；
* `.tsv` 的 sha256 与自述里的 `table.sha256` 必须一致（不一致就是拿着被换掉的表在作答）；
* `--merge-with` 把另一份已有 manifest（`from-symtab.py` 的产物）并进来：同 (版本, 命名空间)
  只允许一份，两份并存就是两个基准；
* `lineage` 由调用方按版本顺序给（版本号是不透明标识，**不从版本号排序**）；
* 写完之后把 out-dir 里每张表重新算一次 sha——「我复制了」和「读到的就是我写的那份」不是一回事。
"""

from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import sys
from pathlib import Path


def decompress(raw: bytes) -> bytes:
    """指纹一律取**未压缩内容**：`.tsv.gz` 与 `.tsv` 是同一份表的两种存法，内容相同才是同一张表。"""
    return gzip.decompress(raw) if raw[:2] == bytes((0x1F, 0x8B)) else raw


def fail(message: str) -> "NoReturn":
    print("manifest-from-properties: " + message, file=sys.stderr)
    raise SystemExit(1)


def entry_key(entry: dict) -> str:
    return entry["version"] + "/" + entry["namespace"]


def parse_properties(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        text = line.strip()
        if not text or text.startswith("#"):
            continue
        key, _, value = text.partition("=")
        if not key or not value:
            fail(str(path) + ":" + str(number) + " 不是 key=value：" + line)
        values[key] = value
    return values


def read_properties_table(properties_path: Path) -> dict:
    properties = parse_properties(properties_path)
    if properties.get("format") != "version-table v1":
        fail(str(properties_path) + " 的 format 不是 version-table v1")
    table_name = properties.get("table")
    if not table_name:
        fail(str(properties_path) + " 缺 table=")
    table_path = properties_path.parent / table_name
    if not table_path.is_file():
        fail(str(table_path) + " 不存在")
    actual = hashlib.sha256(decompress(table_path.read_bytes())).hexdigest()
    declared = properties.get("table.sha256", "")
    if actual != declared:
        fail(table_name + " 的 sha256 = " + actual + "，自述写的是 " + declared)

    # properties 里的键带 `source.` 前缀（它们与 table= / rows= 同一张表），manifest 的 source 是一层对象，
    # 键要不带前缀——否则自述里会长出 `source.source.client.jar` 这种读起来像笔误的键。
    source = {key[len("source."):]: value for key, value in properties.items()
              if key.startswith("source.")}
    if not any(key.endswith(".sha256") for key in source):
        fail(str(properties_path) + " 的 source 里没有任何指纹（*.sha256）")

    members_covered = properties.get("coverage.members", "true") != "false"
    coverage = []
    for part in properties.get("coverage", "").split(","):
        prefix = part.strip()
        if prefix:
            coverage.append({"prefix": prefix, "members": members_covered})
    if not coverage:
        # 空前缀 = 「整个名称空间的类名都在表里、成员一格都没覆盖」。混淆版本（没有官方映射）用这一档，
        # 判定侧因此只会得到「未核」，拿不到「不存在」。
        if properties.get("coverage.members") != "false":
            fail(str(properties_path) + " 没有 coverage=，也不是「成员不覆盖」那一档")
        coverage.append({"prefix": "", "members": False})
    if not coverage:
        fail(str(properties_path) + " 没有 coverage=")

    return {
        "version": properties.get("version") or fail(str(properties_path) + " 缺 version="),
        "namespace": properties.get("namespace") or fail(str(properties_path) + " 缺 namespace="),
        "path": table_name,
        "sha256": actual,
        "rows": int(properties.get("rows", "0")),
        "classes": int(properties.get("classes", "0")),
        "members": int(properties.get("members", "0")),
        "hierarchy": properties.get("hierarchy", "true") == "true",
        "coverage": coverage,
        "source": source,
        "generator": properties.get("generator", "unknown"),
        "generator.version": (properties.get("generator.sha256") or "unknown")[:12],
    }


def parse_aliases(specs: list[str], lineage: list[str]) -> dict[str, list[str]]:
    """把 `--alias 规范名=旧名[,旧名…]` 折成 manifest 的 aliases 对象。

    三条拒绝与消费方 `VersionTables.readAliases` 逐条对应：别名只许换名字，不许造出第二个版本——
    指向的规范名必须在 lineage 里、旧名不许与任何真实版本同名、同一个旧名不许挂在两个规范名下。
    """
    aliases: dict[str, list[str]] = {}
    claimed: dict[str, str] = {}
    for spec in specs:
        canonical, _, olds = spec.partition("=")
        canonical = canonical.strip()
        if not canonical or not olds.strip():
            fail("--alias 要写成 规范名=旧名[,旧名…]：" + spec)
        if canonical not in lineage:
            fail("--alias 的规范名 " + canonical + " 不在 lineage 里：旧名不能指向一个没有顺序的版本")
        for old in (name.strip() for name in olds.split(",")):
            if not old:
                fail("--alias " + spec + " 里有空旧名")
            if old in lineage:
                fail("旧名 " + old + " 本身就是 lineage 里的版本：两个名字都能查表，谁是准的没有来源")
            if old in claimed:
                fail("旧名 " + old + " 同时指向 " + claimed[old] + " 与 " + canonical)
            claimed[old] = canonical
            aliases.setdefault(canonical, []).append(old)
    return aliases


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tables", required=True, type=Path, help="含 *.properties 与 *.tsv 的目录")
    parser.add_argument("--out-dir", required=True, type=Path)
    parser.add_argument("--merge-with", type=Path, default=None,
                        help="另一个已有 manifest.json 的目录（如 from-symtab.py 的产物）")
    parser.add_argument("--lineage", required=True, nargs="+",
                        help="全序：所有表的版本顺序（旧 → 新），原样写进 manifest；不解析版本号")
    parser.add_argument("--alias", action="append", default=[], metavar="规范名=旧名[,旧名…]",
                        help="别名（可重复）：同一个版本的第二种写法。只写进 manifest 的 aliases 键，不进 lineage")
    args = parser.parse_args()

    tables: dict[str, dict] = {}
    origin: dict[str, Path] = {}
    for properties_path in sorted(args.tables.glob("*.properties")):
        entry = read_properties_table(properties_path)
        key = entry_key(entry)
        if key in tables:
            fail(key + " 在同目录出现两份（" + tables[key]["path"] + " / " + entry["path"] + "）")
        tables[key] = entry
        origin[key] = args.tables
    if not tables:
        fail(str(args.tables) + " 里没有任何 .properties 表")

    if args.merge_with is not None:
        merged_manifest = args.merge_with / "manifest.json"
        if not merged_manifest.is_file():
            fail(str(merged_manifest) + " 不存在，--merge-with 要靠它认版本与命名空间")
        merged = json.loads(merged_manifest.read_text(encoding="utf-8"))
        if merged.get("formatVersion") != 1:
            fail(str(merged_manifest) + " 的 formatVersion 不是 1")
        for entry in merged.get("tables", []):
            key = entry_key(entry)
            if key in tables:
                if tables[key]["sha256"] != entry["sha256"]:
                    fail(key + " 两边各有一份且 sha256 不同（"
                         + tables[key]["sha256"][:12] + " / " + entry["sha256"][:12]
                         + "）——同版本同命名空间只允许一份，拿两份比对等于换了基准")
                continue
            if not (args.merge_with / entry["path"]).is_file():
                fail(str(args.merge_with / entry["path"]) + " 不存在（" + str(merged_manifest) + " 登记了它）")
            tables[key] = entry
            origin[key] = args.merge_with

    ordered = list(tables.values())
    versioned = {entry["version"] for entry in ordered}
    lineage = [version for version in args.lineage if version in versioned]
    missing = sorted(versioned - set(lineage))
    if missing:
        fail("这些版本有表却不在 --lineage 里：" + ", ".join(missing))
    aliases = parse_aliases(args.alias, lineage)

    args.out_dir.mkdir(parents=True, exist_ok=True)
    for entry in ordered:
        key = entry_key(entry)
        source_file = origin[key] / entry["path"]
        target_file = args.out_dir / entry["path"]
        if source_file.resolve() != target_file.resolve():
            target_file.write_bytes(source_file.read_bytes())
        actual = hashlib.sha256(decompress(target_file.read_bytes())).hexdigest()
        if actual != entry["sha256"]:
            fail(str(target_file) + " 落到 out-dir 之后的 sha256 = " + actual + "，manifest 记的是 " + entry["sha256"])

    document = {"formatVersion": 1, "lineage": lineage}
    if aliases:
        document["aliases"] = aliases
    document["tables"] = ordered
    (args.out_dir / "manifest.json").write_text(
        json.dumps(document,
                   ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8")
    for entry in ordered:
        print("manifest-from-properties: " + entry_key(entry)
              + " classes=" + str(entry["classes"]) + " members=" + str(entry["members"])
              + " hierarchy=" + ("present" if entry["hierarchy"] else "absent")
              + " from=" + origin[entry_key(entry)].name
              + " sha=" + entry["sha256"][:12])
    print("manifest-from-properties: 写入 " + str(args.out_dir / "manifest.json")
          + "（" + str(len(ordered)) + " 张表，lineage " + ", ".join(lineage) + "）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
