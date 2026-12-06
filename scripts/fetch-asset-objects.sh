#!/usr/bin/env bash
# 把素材索引里**选中的对象**落到 `<meta>/assets/objects/<xx>/<hash>`（带 sha1 与大小核对）。
#
# 为什么需要它：`fetch-vanilla-profile.sh` 只落素材**索引**（`assets/indexes/<id>.json`），
# 不落对象。本机那份 meta 里对象是本来就在的，所以这个缺口从没暴露；干净 runner 上从零开始，
# 少了这一步客户端启动时就找不到资源。
#
# 为什么不干脆下全量：1.20.1 的索引里 **624.4 MiB / 3600 个对象**，其中 `minecraft/sounds/`
# 就占 **520.3 MiB / 3416 个**。而 1.19.3 起内置资源搬进了 client jar——索引里只有 7 张
# panorama 纹理，`minecraft/lang/en_us.json` 根本不在对象里。所以：
#   * 只验「起得来」：去掉音频后 **104.1 MiB / 184 个**；
#   * 要听声音才需要那 520 MiB。
# 默认就是「去掉音频」这一档；`--all`（或 `--no-exclude`）才是全量。
#
# 每个对象都按**索引里的 sha1**核对（对象路径本身就是它的 sha1），大小不符也重下：
# 「文件在了」不等于「文件对了」——半截文件在磁盘上与完整文件长得一模一样。
#
# 用法：
#   bash scripts/fetch-asset-objects.sh --meta <meta 目录> [--version 1.20.1] [--index 5]
#                                       [--exclude <前缀>]… [--all] [--jobs 16]
# 输出：`ASSETS_HOST …` / `ASSETS_INDEX …` / 末尾 `FETCH_ASSETS_OK …`；
#       任何一件失败即 `FETCH_ASSETS_FAILED kind=… …` 并以 3 退出。
set -uo pipefail

PY=${PYTHON:-python}
command -v "$PY" >/dev/null 2>&1 || { PY=python3; }
command -v "$PY" >/dev/null 2>&1 || { echo "找不到 python（用 PYTHON 指一个）" >&2; exit 2; }

exec "$PY" - "$@" <<'PYTHON'
import hashlib, io, json, os, sys, urllib.request
from concurrent.futures import ThreadPoolExecutor

RESOURCES = "https://resources.download.minecraft.net"
# 默认排除的**音频**：索引里 `minecraft/sounds/` 一项就占 520.3 MiB / 3416 个对象，
# 而「起得来」这条判据不需要声音。要听声音就 `--all`。
DEFAULT_EXCLUDE = ["minecraft/sounds/"]

USAGE = ("用法: fetch-asset-objects.sh --meta <meta 目录> [--version 1.20.1] [--index 5]"
         " [--exclude <前缀>]… [--all] [--jobs 16]")


def fail(kind, detail, url=""):
    print("FETCH_ASSETS_FAILED kind=%s%s %s" % (kind, (" url=" + url) if url else "", detail))
    sys.exit(3)


def parse(argv):
    options = {"meta": None, "version": "1.20.1", "index": None, "exclude": list(DEFAULT_EXCLUDE),
               "jobs": 16}
    position = 0
    while position < len(argv):
        token = argv[position]
        if token == "--meta" and position + 1 < len(argv):
            options["meta"] = argv[position + 1]; position += 2
        elif token == "--version" and position + 1 < len(argv):
            options["version"] = argv[position + 1]; position += 2
        elif token == "--index" and position + 1 < len(argv):
            options["index"] = argv[position + 1]; position += 2
        elif token == "--exclude" and position + 1 < len(argv):
            options["exclude"].append(argv[position + 1]); position += 2
        elif token in ("--all", "--no-exclude"):
            options["exclude"] = []; position += 1
        elif token == "--jobs" and position + 1 < len(argv):
            options["jobs"] = int(argv[position + 1]); position += 2
        else:
            print(USAGE)
            sys.exit(2)
    if not options["meta"]:
        print(USAGE)
        sys.exit(2)
    return options


def sha1_of(path):
    digest = hashlib.sha1()
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def download(url, target, expected_size, expected_sha1):
    """下到 `.part` 再改名：半截文件不许以最终名字出现在磁盘上。

    `expected_size` 为 None 时只核对 sha1（索引文件自带 size 与 sha1 两种形态都走这里）。
    """
    request = urllib.request.Request(url, headers={"User-Agent": "unimute-assets/1"})
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            payload = response.read()
    except Exception as problem:                      # 网络层错误：URL + 原因一起报，不吞
        fail("download", repr(problem), url)
    if expected_size is not None and expected_size >= 0 and len(payload) != expected_size:
        fail("size", "索引写 %d 字节，下载到 %d 字节" % (expected_size, len(payload)), url)
    actual = hashlib.sha1(payload).hexdigest()
    if expected_sha1 and actual != expected_sha1:
        fail("sha1", "索引写 %s，下载到 %s" % (expected_sha1, actual), url)
    os.makedirs(os.path.dirname(target), exist_ok=True)
    temporary = target + ".part"
    with open(temporary, "wb") as handle:
        handle.write(payload)
    os.replace(temporary, target)


def place_object(item):
    """一个对象：在、大小对、sha1 也对就跳过；否则重下。返回 "ok" / "skip"。"""
    objects_dir, spec = item[0], item[1]
    hash_of = spec["hash"]
    target = os.path.join(objects_dir, hash_of[:2], hash_of)
    if os.path.isfile(target) and os.path.getsize(target) == spec["size"] and sha1_of(target) == hash_of:
        return "skip"
    download("%s/%s/%s" % (RESOURCES, hash_of[:2], hash_of), target, spec["size"], hash_of)
    return "ok"


def load_index(options):
    """取索引：meta 里有就用，没有就按版本 json 里的 assetIndex 落地（同样核对 sha1）。"""
    meta = options["meta"]
    if options["index"]:
        index_id = options["index"]
        index_path = os.path.join(meta, "assets", "indexes", index_id + ".json")
        if not os.path.isfile(index_path):
            fail("assets-index", "指定的索引不存在：%s（先跑 fetch-vanilla-profile.sh）" % index_path)
        return index_id, json.load(io.open(index_path, encoding="utf-8"))
    version_json = os.path.join(meta, "versions", options["version"], options["version"] + ".json")
    if not os.path.isfile(version_json):
        fail("version-json", "没有版本 json：%s（先跑 fetch-vanilla-profile.sh）" % version_json)
    profile = json.load(io.open(version_json, encoding="utf-8"))
    declared = profile.get("assetIndex") or {}
    index_id = declared.get("id")
    if not index_id or not declared.get("url"):
        fail("assets-index", "版本 json 里没有 assetIndex.id/url：%s" % version_json)
    index_path = os.path.join(meta, "assets", "indexes", index_id + ".json")
    if not os.path.isfile(index_path):
        download(declared["url"], index_path, None, declared.get("sha1", ""))
    return index_id, json.load(io.open(index_path, encoding="utf-8"))


def main():
    options = parse(sys.argv[1:])
    index_id, index = load_index(options)
    objects = index.get("objects") or {}
    if not objects:
        fail("assets-index", "索引里 objects 为空（索引 %s）" % index_id)
    selected, excluded_bytes, excluded_count = [], 0, 0
    for name, spec in objects.items():
        if any(name.startswith(prefix) for prefix in options["exclude"]):
            excluded_count += 1
            excluded_bytes += spec.get("size", 0)
            continue
        selected.append((name, spec))
    objects_dir = os.path.join(options["meta"], "assets", "objects")
    print("ASSETS_HOST platform=%s exclude=%s jobs=%d"
          % (sys.platform, ",".join(options["exclude"]) or "none", options["jobs"]))
    print("ASSETS_INDEX id=%s objects=%d excluded=%d excluded_mib=%.1f selected=%d selected_mib=%.1f"
          % (index_id, len(objects), excluded_count, excluded_bytes / 1048576.0,
             len(selected), sum(spec.get("size", 0) for _, spec in selected) / 1048576.0))
    with ThreadPoolExecutor(options["jobs"]) as pool:
        results = list(pool.map(place_object, [(objects_dir, spec) for _, spec in selected]))
    print("FETCH_ASSETS_OK index=%s selected=%d downloaded=%d skipped=%d bytes=%d"
          % (index_id, len(selected), results.count("ok"), results.count("skip"),
             sum(spec.get("size", 0) for _, spec in selected)))


main()
PYTHON
