#!/usr/bin/env python3
"""「加载器版本 → Minecraft 版本」表：只收能说出依据的行，答不出来的宁可不收。

为什么单列一张表：模组的依赖声明里给的往往是**加载器**版本区间（`[47,)`、`[21.1,)`），
而相容性判定要拿 MC 版本比。两种写法之间的换算只能来自一份可复核的对照，不能靠「看着像」。

三条口径：

1. **Forge**：官方 Maven 的版本串本身就是 `<MC 版本>-<Forge 版本>`（`1.20.1-47.4.28`），
   所以每一条都能指回 metadata 里的原文。这里不猜任何区间，区间由已发布的端点算出来。
2. **NeoForge**：只认官方发布物（`maven.neoforged.net` / `neoforged.net`）。取不到就**不写这一档**，
   并把「为什么没写」连同要取什么一起记进 `sources.neoforge`——编一条比缺一条糟，
   下游会拿它判兼容。模组自己 mods.toml 里声明的区间**不是**版本对照的证据（那是模组的选择，不是加载器的编号）。
3. **fabricloader**：编号与 MC 版本无关，一律不映射。硬映射会造出假结论。

用法：

    python tools/version-table/loader-versions.py --out libs/version-tables/loader-versions.json
"""

from __future__ import annotations

import argparse
import json
import re
import sys
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

FORGE_METADATA = "https://maven.minecraftforge.net/net/minecraftforge/forge/maven-metadata.xml"
NEOFORGE_METADATA = "https://maven.neoforged.net/releases/net/neoforged/neoforge/maven-metadata.xml"
FABRICLOADER_METADATA = "https://maven.fabricmc.net/net/fabricmc/fabric-loader/maven-metadata.xml"
USER_AGENT = "Mozilla/5.0 (compatible; unimute-version-tables/1)"

# 判据顺序：偶发 4xx/5xx 时先重试一次，仍失败就如实写进产物，不猜。
NEOFORGE_PROBE = ("maven.neoforged.net", "releases 元数据 / installer 里的 version.json#inheritsFrom")


def fetch(url: str, timeout: int = 60) -> str:
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(request, timeout=timeout) as response:
        return response.read().decode("utf-8", "replace")


def version_key(text: str):
    return tuple(int(part) if part.isdigit() else 0 for part in re.split(r"[.-]", text))


def collect(target_versions, catalogue):
    """官方 Maven 里每一条 `<MC>-<loader>` 都是证据；按 MC 版本分组后算出端点。"""
    groups: dict[str, list[str]] = {}
    for entry in catalogue:
        groups.setdefault(entry["minecraft"], []).append(entry["loader"])
    records = {}
    for version in target_versions:
        loaders = sorted(groups.get(version, []), key=version_key)
        if not loaders:
            records[version] = {
                "forge": None,
                "reason": "Forge 的官方 Maven 里没有这个版本的任何发布物（不存在可换算的编号）",
            }
            continue
        first, last = loaders[0], loaders[-1]
        major = first.split(".")[0]
        if any(item.split(".")[0] != major for item in loaders):
            raise SystemExit("%s: Forge 版本跨了多个主编号（%s）——这份对照不能只用一个区间表达"
                             % (version, sorted({item.split('.')[0] for item in loaders})))
        records[version] = {
            "forge": {
                "range": "[%s,%d.0.0)" % (first, int(major) + 1),
                "observed": {"min": first, "max": last, "count": len(loaders)},
                "evidence": FORGE_METADATA + " -> " + version + "-" + last,
            }
        }
    return records


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sources", type=Path, default=Path(__file__).resolve().parent / "sources.json")
    parser.add_argument("--out", type=Path, default=Path("libs/version-tables/loader-versions.json"))
    args = parser.parse_args(argv)

    sources = json.loads(args.sources.read_text(encoding="utf-8"))
    target_versions = list(sources["lineage"])

    forge_xml = fetch(FORGE_METADATA)
    catalogue = []
    for raw in re.findall(r"<version>([^<]+)</version>", forge_xml):
        match = re.match(r"^([0-9][^-]*)-([0-9][^-]*)$", raw)
        if match:
            catalogue.append({"minecraft": match.group(1), "loader": match.group(2), "artifact": raw})
    if not catalogue:
        raise SystemExit("Forge maven-metadata.xml 里一条 `<MC>-<loader>` 版本串都没解析出来")

    records = collect(target_versions, catalogue)

    status = {"forge": {"url": FORGE_METADATA, "pairs": len(catalogue),
                        "minecraft.versions": len({item['minecraft'] for item in catalogue})}}
    try:
        fetch(NEOFORGE_METADATA, timeout=30)
        status["neoforge"] = {"url": NEOFORGE_METADATA, "reachable": True}
        raise SystemExit("NeoForge 元数据现在可达了：请把 neoforge 一档按同样方式补进 collect()，"
                         "不要留着「不可达」这条说明")
    except SystemExit:
        raise
    except Exception as error:  # 取不到是事实，不是错误：写清楚取不到什么。
        status["neoforge"] = {
            "url": NEOFORGE_METADATA,
            "reachable": False,
            "error": type(error).__name__ + ": " + str(error)[:120],
            "policy": "不写这一档：取不到官方对照就不编。要补时把 maven.neoforged.net 的版本元数据"
                      "（或 installer 里的 version.json#inheritsFrom）取回来，按 forge 同样的方式入表。",
        }
    status["fabricloader"] = {
        "url": FABRICLOADER_METADATA,
        "mapped": False,
        "policy": "fabricloader 的编号与 Minecraft 版本无关（0.15.x 能带 1.20.1，也能带 1.21.1）。"
                  "硬映射会把「不相干」变成「兼容/不兼容」，那是个假结论，所以这一档一条都不收。",
    }

    payload = {
        "formatVersion": 1,
        "generated.at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "generator": "tools/version-table/loader-versions.py",
        "rule": "只收官方发布物能直接证明的对照；每个区间都能指回一条原文。",
        "sources": status,
        "versions": records,
    }
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    covered = sum(1 for value in records.values() if value.get("forge"))
    print(json.dumps({"out": str(args.out), "versions": len(records), "forge.covered": covered,
                      "neoforge": status["neoforge"].get("reachable", False),
                      "fabricloader.mapped": False}, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())
