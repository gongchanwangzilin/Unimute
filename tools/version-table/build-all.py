#!/usr/bin/env python3
"""按 `sources.json` 把一批版本的表生成出来，再组装 manifest。

`sources.json` 是**输入清单**：每个版本的版本 json / 客户端 jar / 官方映射的下载地址与官方 sha1，
以及谱系顺序。它随仓库提交，所以任何人拿它 + 官方站点就能把 45 张表逐字节复算出来；jar 本身不进仓库。

三个名字来源逐版本判定，判据是证据不是传闻：

1. version json 里有 `downloads.client_mappings` → `namespace=mojmap`，官方 ProGuard 映射，成员级可判；
2. 没有映射，但 jar 里**有** `net/minecraft/**` 条目 → 该版本发布的就是官方名，`mappings.format=identity`；
3. 没有映射、jar 里全是混淆名 → `namespace=obf`，只收类行（`member.judgeable=false`）。
   这一档的成员级判定不可能成立，判定侧要 mojmap 表，拿到 obf 表会按 `XV_NOT_COMPARABLE_NAMESPACE` 拒。

既不满足 2 也不满足 3 的形态（映射缺失、jar 里又只有零星几个 `net/minecraft/` 类）一律停下报错：
那说明我们对这个版本的判断本身有问题，猜一个就等于给整批表定错基准。
"""

from __future__ import annotations

import argparse
import hashlib
import importlib.util
import json
import sys
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent


def load_module(name: str, path: Path):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def sha1_file(path: Path) -> str:
    digest = hashlib.sha1()
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def jar_shape(path: Path) -> tuple[int, int]:
    """(net/minecraft/ 下的类数, 其余类数)。去混淆版本的第一个数就是全部类。"""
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


def plan(version: str, source: dict) -> dict:
    mappings = source.get("mappings.url")
    if mappings:
        return {"namespace": "mojmap", "authority": "official", "mapping": True, "members": True}
    named = source["jar.named_classes"]
    other = source["jar.obfuscated_classes"]
    total = named + other
    # 两侧都有尾巴：混淆版里仍有几十个类从来不被混淆（含 net/minecraft/client/main/Main），
    # 去混淆版里也有几百个类根本不在 net/minecraft/ 下（com/mojang、库）。所以用比例而不是「全有/全无」，
    # 中间那一段（既不像混淆也不像去混淆）一律停：那是我们的判据出了问题，不是版本的问题。
    share = named / total if total else 0.0
    if share <= 0.05:
        return {"namespace": "obf", "authority": "obfuscated", "mapping": False, "members": False}
    if share >= 0.90:
        return {"namespace": "mojmap", "authority": "official", "mapping": False, "members": True}
    raise SystemExit(
        "%s: 既没有官方映射，jar 的命名形态也不干净（net/minecraft/ %d 个、其余 %d 个，官方名占比 %.1f%%）——"
        "这一档的判据本身不成立，先查清再说，不许猜" % (version, named, other, share * 100))


def _rewrite(values: dict, table: str) -> str:
    out = []
    for key, value in values.items():
        out.append("%s=%s" % (key, table if key == "table" else value))
    return chr(10).join(out) + chr(10)


def dedupe(out_dir: Path, version: str, namespace: str) -> None:
    """内容相同的两张表只存一份：manifest 里两条自述指向同一个文件，各自的 provenance 仍是自己的。

    版本不同但字节相同是常事（1.16 与 1.16.1、1.20.3 与 1.20.4、26.1 与 26.1.1 都是这样）。
    这不是「合并版本」——它们的客户端 jar sha1 不同，自述不同，只是符号面恰好一字不差。
    """
    props = sorted(out_dir.glob("%s-%s-*.properties" % (version, namespace)),
                   key=lambda path: path.stat().st_mtime)
    if not props:
        raise SystemExit("%s/%s 生成之后找不到自述文件" % (version, namespace))
    own = props[-1]
    values = {}
    for line in own.read_text(encoding="utf-8").splitlines():
        key, _, value = line.partition("=")
        values[key] = value
    table, digest = values.get("table"), values.get("table.sha256")
    if not table or not digest:
        raise SystemExit("%s 的自述缺 table=/table.sha256=" % own.name)
    for other in out_dir.glob("*.properties"):
        if other == own:
            continue
        other_values = {}
        for line in other.read_text(encoding="utf-8").splitlines():
            key, _, value = line.partition("=")
            other_values[key] = value
        if other_values.get("namespace") != namespace or other_values.get("table.sha256") != digest:
            continue
        if other_values.get("table") == table:
            continue
        own.write_text(_rewrite(values, other_values["table"]), encoding="utf-8")
        own_file = out_dir / table
        if own_file.is_file():
            own_file.unlink()
        print("[%s] 内容与 %s 相同，共用一份表文件（sha %s）"
              % (version, other_values.get("version"), digest[:8]), flush=True)
        return


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sources", type=Path, default=HERE / "sources.json")
    parser.add_argument("--artifacts", type=Path, required=True, help="客户端 jar 与映射所在的目录（不进仓）")
    parser.add_argument("--libraries-root", type=Path, required=True, help="库 jar 根目录（不进仓）")
    parser.add_argument("--out-dir", type=Path, default=Path("libs/version-tables"))
    parser.add_argument("--versions", help="逗号分隔的版本子集；省略则整条谱系")
    parser.add_argument("--manifest-only", action="store_true", help="只组装 manifest，不重新生成表")
    parser.add_argument("--generator", default="tools/version-table/gen.py")
    args = parser.parse_args(argv)

    sources = json.loads(args.sources.read_text(encoding="utf-8"))
    lineage = list(sources["lineage"])
    if args.versions:
        versions = [v.strip() for v in args.versions.split(",") if v.strip()]
        unknown = [v for v in versions if v not in sources["versions"]]
        if unknown:
            raise SystemExit("sources.json 里没有这些版本：%s" % ", ".join(unknown))
    else:
        # 谱系里可能有「本地已有、但没有官方下载记录」的构建（26.3-snapshot-2）：它不进生成队列，
        # 但仍在 lineage 里，manifest 组装时照常带上它那张已有的表。
        versions = []
        for v in lineage:
            if v in sources["versions"]:
                versions.append(v)
            else:
                print("skip（无官方下载记录，沿用已有表）: " + v, flush=True)

    gen = load_module("version_table_gen", HERE / "gen.py")
    args.out_dir.mkdir(parents=True, exist_ok=True)
    summary = []
    if not args.manifest_only:
        for version in versions:
            source = sources["versions"][version]
            room = args.artifacts / version
            jar = room / "client.jar"
            if not jar.is_file():
                raise SystemExit("%s: 缺客户端 jar %s" % (version, jar))
            actual = sha1_file(jar)
            if actual != source["client.sha1"]:
                raise SystemExit("%s: 客户端 jar 的 sha1 = %s，sources.json 记的是 %s"
                                 % (version, actual, source["client.sha1"]))
            named, other = jar_shape(jar)
            if (named, other) != (source["jar.named_classes"], source["jar.obfuscated_classes"]):
                raise SystemExit("%s: jar 形态与 sources.json 不一致（net/minecraft/ %d/%d，其余 %d/%d）"
                                 % (version, named, source["jar.named_classes"],
                                    other, source["jar.obfuscated_classes"]))
            decision = plan(version, source)
            extra = []
            if decision["mapping"]:
                mapping_path = room / "client-mappings.txt"
                if not mapping_path.is_file():
                    raise SystemExit("%s: 缺映射表 %s" % (version, mapping_path))
                if sha1_file(mapping_path) != source["mappings.sha1"]:
                    raise SystemExit("%s: 映射表的 sha1 与 sources.json 不一致" % version)
                extra += ["--tiny", str(mapping_path),
                          "--mappings-url", source["mappings.url"],
                          "--mappings-sha1", source["mappings.sha1"]]
            if not decision["members"]:
                extra += ["--no-members", "--coverage", ""]
            table_argv = [
                "--version", version,
                "--namespace", decision["namespace"],
                "--jar", str(jar),
                "--version-json", str(room / "version.json"),
                "--libraries-root", str(args.libraries_root),
                "--out-dir", str(args.out_dir),
                "--generator", args.generator,
                "--names-authority", decision["authority"],
                "--client-name", "%s-client.jar" % version,
                "--client-url", source["client.url"],
                "--client-sha1", source["client.sha1"],
                "--version-url", source["version.url"],
            ] + extra
            print("[%s] namespace=%s authority=%s members=%s named=%d obfuscated=%d"
                  % (version, decision["namespace"], decision["authority"], decision["members"], named, other),
                  flush=True)
            # 同一 (版本, 命名空间) 只许留一份：这次没被重写的旧产物就是被替换掉的基准，
            # 留着会让 manifest 组装报「同键两份」。
            pattern = "%s-%s-*" % (version, decision["namespace"])
            stale = {path.name: path.stat().st_mtime for path in args.out_dir.glob(pattern)
                     if path.suffix in (".tsv", ".gz", ".properties")}
            gen.main(table_argv)
            for name, written_at in stale.items():
                path = args.out_dir / name
                if path.is_file() and path.stat().st_mtime == written_at:
                    path.unlink()
            dedupe(args.out_dir, version, decision["namespace"])
            summary.append({"version": version, "namespace": decision["namespace"],
                            "authority": decision["authority"], "members": decision["members"],
                            "jar.named_classes": named, "jar.obfuscated_classes": other})

    manifest_mod = load_module("manifest_from_properties", HERE / "manifest-from-properties.py")
    alias_args = []
    for canonical, olds in sorted((sources.get("aliases") or {}).items()):
        alias_args += ["--alias", canonical + "=" + ",".join(olds)]
    saved_argv = sys.argv
    sys.argv = [str(HERE / "manifest-from-properties.py"),
                "--tables", str(args.out_dir), "--out-dir", str(args.out_dir),
                "--lineage"] + lineage + alias_args
    try:
        code = manifest_mod.main()
    finally:
        sys.argv = saved_argv
    if code != 0:
        return code
    if summary:
        report = args.out_dir / "build-report.json"
        report.write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print("build-all: 写了 " + str(report))
    return 0


if __name__ == "__main__":
    sys.exit(main())
