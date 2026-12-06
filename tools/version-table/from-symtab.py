#!/usr/bin/env python3
"""把随包发布的 ``unimute-symtab/1`` 表翻译成本判定消费的 ``version-table v1`` 表。

两套格式属于两件事：

* ``unimute-symtab/1``（`dev.unimute.symtab.SymbolTable` 读）回答「某版本里有哪些符号」，
  只记**每个类自己声明的**成员，没有 super/interfaces 链。
* ``version-table v1``（`dev.unimute.preflight.version.VersionTables` 读）是本判定流水线的输入，
  多两列（super、覆盖档位）与一份 manifest。

所以这里翻译的是**格式**，不是数据：行集合一一对应，唯一增加的是别名行——上游映射表会把同一个成员
登记两个名字，symtab 把另一个名字记成别名，判定侧按「主名或别名命中都算有」处理，于是别名也要成为
独立一行，否则调用别名的那一处会被判成「引用了不存在的成员」。

**没有父子链这件事不隐瞒**：manifest 里写 ``"hierarchy": false``，判定侧读到它就把「查不到」记成
未核而不是不存在（`SymbolTable#memberStatus`）。把这些表当成有链的表用，会把继承来的成员判成模组
引用不存在的东西——方向错在最贵的一侧。

三道自检（任一不符即失败，不产出表）：

1. 表头声明的 classes / members / aliases 与正文实际行数一致；
2. 文本指纹与文件名里的 ``<sha12>`` 一致；
3. 翻译结果的类数与成员数与 provenance 的 ``counts`` 一致（自述不是事实，两边必须对上）。
"""

from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import sys
from pathlib import Path

FORMAT = "unimute-symtab/1"
HEADER_LINES = 6
GENERATOR = "tools/version-table/from-symtab.py"
GENERATOR_VERSION = "1"


def fail(message: str) -> "NoReturn":
    print("from-symtab: " + message, file=sys.stderr)
    raise SystemExit(1)


def read_symtab(path: Path) -> dict:
    """读一张 symtab：返回 header + 行集合 + 内容指纹。任何结构问题都失败，不返回空表。"""
    raw = path.read_bytes()
    try:
        payload = gzip.decompress(raw)
    except OSError as error:
        fail(str(path) + " 不是有效的 gzip：" + str(error))
    content_sha = hashlib.sha256(payload).hexdigest()

    stem = path.name[: -len(".symtab.gz")]
    if "--" not in stem:
        fail(str(path) + " 文件名不是 <version>--<sha12>.symtab.gz")
    version, sha12 = stem.rsplit("--", 1)
    if len(sha12) != 12:
        fail(str(path) + " 文件名不带 --<sha12> 内容指纹")
    if not content_sha.startswith(sha12):
        fail(str(path) + " 文件名说 " + sha12 + "，内容是 " + content_sha[:12])

    lines = payload.decode("utf-8").split("\n")
    while lines and lines[-1] == "":
        lines.pop()
    if len(lines) < HEADER_LINES or lines[0] != FORMAT:
        fail(str(path) + " 表头不是 " + FORMAT)

    header = {}
    for line in lines[1:HEADER_LINES]:
        key, _, value = line.partition("=")
        if not key or not value:
            fail(str(path) + " 表头行不是 key=value：「" + line + "」")
        header[key] = value
    if header.get("version") != version:
        fail(str(path) + " 文件名说版本 " + version + "，表里写的是 " + header.get("version", "?"))
    if not header.get("namespace"):
        fail(str(path) + " 表头没有 namespace")

    classes: list[str] = []
    members: list[tuple[str, str, str, str]] = []
    aliases: list[tuple[str, str, str, str]] = []
    seen: set[str] = set()
    for number, line in enumerate(lines[HEADER_LINES:], start=HEADER_LINES + 1):
        cells = line.split("\t")
        kind = cells[0]
        if kind == "C":
            if len(cells) != 2:
                fail(str(path) + ":" + str(number) + " 类行列数不对")
            if cells[1] in seen:
                fail(str(path) + ":" + str(number) + " 类 " + cells[1] + " 重复声明")
            seen.add(cells[1])
            classes.append(cells[1])
        elif kind in ("M", "F"):
            if len(cells) != 4:
                fail(str(path) + ":" + str(number) + " 成员行列数不对")
            if cells[1] not in seen:
                fail(str(path) + ":" + str(number) + " 成员行引用了未声明的类 " + cells[1])
            members.append(("METHOD" if kind == "M" else "FIELD", cells[1], cells[2], cells[3]))
        elif kind == "A":
            if len(cells) != 5:
                fail(str(path) + ":" + str(number) + " 别名行列数不对")
            if cells[2] not in seen:
                fail(str(path) + ":" + str(number) + " 别名行引用了未声明的类 " + cells[2])
            aliases.append(("METHOD" if cells[1] == "M" else "FIELD", cells[2], cells[3], cells[4]))
        else:
            fail(str(path) + ":" + str(number) + " 不认识的行类型「" + kind + "」")

    for key, actual in (("classes", len(classes)), ("members", len(members)), ("aliases", len(aliases))):
        declared = header.get(key)
        if declared is None or int(declared) != actual:
            fail(str(path) + " 表头 " + key + "=" + str(declared) + "，正文是 " + str(actual))

    return {
        "path": path,
        "version": version,
        "namespace": header["namespace"],
        "contentSha256": content_sha,
        "classes": classes,
        "members": members,
        "aliases": aliases,
    }


def write_table(table: dict, out_dir: Path) -> dict:
    """把一张 symtab 写成 version-table v1 + manifest 条目。"""
    rows: list[str] = []
    for owner in table["classes"]:
        rows.append("CLASS\t" + owner + "\t-\t-\t-\t-\t0\tfull")
    seen: set[tuple[str, str, str, str]] = set()
    for kind, owner, name, descriptor in table["members"]:
        rows.append(kind + "\t" + owner + "\t" + name + "\t" + descriptor + "\t-\t-\t0\tfull")
        seen.add((kind, owner, name, descriptor))
    alias_rows = 0
    for kind, owner, name, descriptor in table["aliases"]:
        key = (kind, owner, name, descriptor)
        if key in seen:
            continue
        rows.append(kind + "\t" + owner + "\t" + name + "\t" + descriptor + "\t-\t-\t0\tfull")
        seen.add(key)
        alias_rows += 1

    text = "# version-table v1\n" + "\n".join(rows) + "\n"
    payload = text.encode("utf-8")
    sha = hashlib.sha256(payload).hexdigest()
    file_name = table["version"] + "-" + table["namespace"] + "-" + sha[:8] + ".tsv"
    out_dir.mkdir(parents=True, exist_ok=True)
    (out_dir / file_name).write_bytes(payload)

    return {
        "version": table["version"],
        "namespace": table["namespace"],
        "path": file_name,
        "sha256": sha,
        "rows": len(rows),
        "classes": len(table["classes"]),
        "members": len(table["members"]) + alias_rows,
        # 这份数据里没有 super/interfaces：判定侧读到 false 就把「查不到」记成未核。
        "hierarchy": False,
        "coverage": [{"prefix": "net/minecraft/", "members": True}],
        "source": {
            "symtab.file": table["path"].name,
            "symtab.file.sha256": hashlib.sha256(table["path"].read_bytes()).hexdigest(),
            "symtab.content.sha256": table["contentSha256"],
            "symtab.generator": table["provenance"]["generator"]["name"],
            "client.jar": table["provenance"]["sources"]["jar"],
            "client.jar.sha256": table["provenance"]["sources"]["jarSha256"],
            "mapping": table["provenance"]["sources"]["mapping"],
            "mapping.sha256": table["provenance"]["sources"]["mappingSha256"],
        },
        "generator": GENERATOR,
        "generator.version": GENERATOR_VERSION,
        "_aliasRows": alias_rows,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--symtab", required=True, type=Path, help="随包发布的 symtab 目录")
    parser.add_argument("--out-dir", required=True, type=Path, help="产出 version-table 目录")
    parser.add_argument("--versions", nargs="*", default=None, help="只翻译这些版本；默认 lineage 里所有 intermediary 版本")
    args = parser.parse_args()

    lineage_path = args.symtab / "lineage.json"
    if not lineage_path.is_file():
        fail(str(lineage_path) + " 不存在：没有谱系就没有版本顺序")
    lineage = json.loads(lineage_path.read_text(encoding="utf-8"))
    if lineage.get("format") != "unimute-version-lineage/1":
        fail(str(lineage_path) + " 格式不是 unimut-version-lineage/1")

    wanted = args.versions if args.versions else list(lineage["versions"])
    entries = []
    kept_versions = []
    for version in wanted:
        file_name = lineage["tables"].get(version)
        if file_name is None:
            fail("谱系里没有版本「" + version + "」的表")
        table = read_symtab(args.symtab / file_name)
        provenance_path = args.symtab / (file_name[: -len(".symtab.gz")] + ".provenance.json")
        if not provenance_path.is_file():
            fail(str(provenance_path) + " 不存在：没有 provenance 就没有覆盖凭据")
        provenance = json.loads(provenance_path.read_text(encoding="utf-8"))
        if provenance["contentSha256"] != table["contentSha256"]:
            fail(str(provenance_path) + " 的 contentSha256 与表内容不符")
        if provenance["namespace"] != "intermediary":
            print("from-symtab: 跳过 " + version + "（命名空间 " + provenance["namespace"] + "，与制品字节码不可比）")
            continue
        table["provenance"] = provenance
        counts = provenance["counts"]
        if counts["classes"] != len(table["classes"]):
            fail(version + " 翻译出 " + str(len(table["classes"])) + " 个类，provenance 说 " + str(counts["classes"]))
        if counts["members"] + counts["aliases"] != len(table["members"]) + len(table["aliases"]):
            fail(version + " 翻译出 " + str(len(table["members"]) + len(table["aliases"]))
                 + " 个成员行，provenance 说 " + str(counts["members"] + counts["aliases"]))
        entry = write_table(table, args.out_dir)
        print("from-symtab: " + version + " classes=" + str(entry["classes"])
              + " members=" + str(entry["members"]) + " aliases=" + str(entry["_aliasRows"])
              + " sha=" + entry["sha256"][:12] + " hierarchy=absent")
        del entry["_aliasRows"]
        entries.append(entry)
        kept_versions.append(version)

    if not entries:
        fail("没有翻译出任何一张表")

    manifest = {
        "formatVersion": 1,
        "lineage": kept_versions,
        "tables": entries,
    }
    (args.out_dir / "manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print("from-symtab: manifest 写入 " + str(args.out_dir / "manifest.json") + "（版本 " + ", ".join(kept_versions) + "）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
