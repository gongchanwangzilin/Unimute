#!/usr/bin/env python3
"""把官方元数据与已下载 jar 的形态抄进 `sources.json`（输入清单，随仓库提交）。

`sources.json` 记的是**「这张表是从哪一份字节长出来的」**，不是我们机器上的路径：

* 版本 json / 客户端 jar / 官方映射的下载地址、官方 sha1、字节数；
* jar 的命名形态（`net/minecraft/**` 类数与其余类数）——它同时是「这版有没有去混淆」的唯一判据，
  生成器据此决定用官方映射、identity 还是 obf 三档之一。

jar 本身不进仓库；这里只留「拿这些 URL 与校验和就能取回同一份字节」这一条链。
"""

from __future__ import annotations

import argparse
import hashlib
import json
import urllib.request
import zipfile
from pathlib import Path

MANIFEST_URL = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"

# 谱系：用户 2026-12-02 定的支持面，按版本发布顺序（旧 → 新）。版本号是不透明标识，
# 这里不做任何解析/排序——26.1 排在 1.21.1 之后只因为这张表这么写。
LINEAGE = [
    "1.13", "1.13.1", "1.13.2",
    "1.14", "1.14.1", "1.14.2", "1.14.3", "1.14.4",
    "1.15", "1.15.1", "1.15.2",
    "1.16", "1.16.1", "1.16.2", "1.16.3", "1.16.4", "1.16.5",
    "1.17", "1.17.1",
    "1.18", "1.18.1", "1.18.2",
    "1.19", "1.19.1", "1.19.2", "1.19.3", "1.19.4",
    "1.20", "1.20.1", "1.20.2", "1.20.3", "1.20.4", "1.20.5", "1.20.6",
    "1.21", "1.21.1", "1.21.2", "1.21.3", "1.21.4", "1.21.5", "1.21.6", "1.21.7", "1.21.8",
    "1.21.9", "1.21.10", "1.21.11",
    # 26.3-snapshot-2 是 26.3 之前的快照构建（仓库里已有它的一张表），排在 26.3 前面。
    "26.3-snapshot-2",
    "26.1", "26.1.1", "26.1.2", "26.2", "26.3",
]

# 现有快照表不在官方发布清单里，它的 jar 不是 piston 上的东西：这一条只保留 url 为 null 的记录，
# 由 gen.py 早先的参数生成过。这里显式列出来，免得它被当成「官方发布版本」混进 45。
LOCAL_ONLY = {"26.3-snapshot-2"}

# 别名：同一个版本的第二种写法（规范名 → 旧名）。只换名字、不造第二个版本，所以它不进 LINEAGE，
# 也不参与任何判定；消费方 `VersionTables` 查询前先折成规范名。
# 依据：Mojang 2025-12-02 公告，2026 年起改用「年.第几次更新」编号，26.1 就是「本来会叫 1.22」的那一版；
# 1.21.11 是 1.x 编号的最后一个版本。
# https://www.minecraft.net/en-us/article/minecraft-new-version-numbering-system
ALIASES = {"26.1": ["1.22"]}


def get(url: str, timeout: int = 60) -> bytes:
    with urllib.request.urlopen(url, timeout=timeout) as response:
        return response.read()


def sha1_of(path: Path) -> str:
    digest = hashlib.sha1()
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def jar_shape(path: Path) -> tuple[int, int]:
    named = 0
    other = 0
    with zipfile.ZipFile(path) as archive:
        for entry in archive.namelist():
            if not entry.endswith(".class") or entry.startswith("META-INF/"):
                continue
            if entry.startswith("net/minecraft/"):
                named += 1
            else:
                other += 1
    return named, other


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--artifacts", type=Path, required=True)
    parser.add_argument("--out", type=Path, default=Path(__file__).resolve().parent / "sources.json")
    args = parser.parse_args(argv)

    catalogue = json.loads(get(MANIFEST_URL))["versions"]
    by_id = {entry["id"]: entry for entry in catalogue}
    sources = {"formatVersion": 1, "catalogue": MANIFEST_URL, "lineage": LINEAGE, "aliases": ALIASES,
               "versions": {}}
    for version in LINEAGE:
        if version in LOCAL_ONLY:
            continue
        entry = by_id.get(version)
        if entry is None:
            raise SystemExit("官方清单里没有版本 «%s»" % version)
        room = args.artifacts / version
        room.mkdir(parents=True, exist_ok=True)
        version_json = room / "version.json"
        if version_json.is_file() and sha1_of(version_json) == entry["sha1"]:
            raw = version_json.read_bytes()
        else:
            raw = get(entry["url"])
            version_json.write_bytes(raw)
        document = json.loads(raw)
        downloads = document.get("downloads") or {}
        client = downloads.get("client") or {}
        mappings = downloads.get("client_mappings") or {}
        record = {
            "type": entry["type"],
            "releaseTime": entry["releaseTime"],
            "version.url": entry["url"],
            "version.sha1": entry["sha1"],
            "client.url": client.get("url"),
            "client.sha1": client.get("sha1"),
            "client.size": client.get("size"),
            "mappings.url": mappings.get("url"),
            "mappings.sha1": mappings.get("sha1"),
            "mappings.size": mappings.get("size"),
            "javaVersion": (document.get("javaVersion") or {}).get("majorVersion"),
            "libraries": len(document.get("libraries") or []),
        }
        jar = room / "client.jar"
        if jar.is_file():
            named, other = jar_shape(jar)
            record["jar.named_classes"] = named
            record["jar.obfuscated_classes"] = other
        sources["versions"][version] = record
        print("%-16s mappings=%-3s named=%s" %
              (version, "yes" if mappings.get("url") else "no", record.get("jar.named_classes")), flush=True)
    args.out.write_text(json.dumps(sources, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print("inventory: 写了 " + str(args.out) + "（" + str(len(sources["versions"])) + " 个版本）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
