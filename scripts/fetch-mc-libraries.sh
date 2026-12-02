#!/usr/bin/env bash
# 备齐「库类归属门禁」需要的三件 Mojang 库，按 Maven 布局落到一个目录里，
# 供 `HostNamespaceOwnershipTest` 用 `UNIMUTE_MC_LIBRARIES` 指过去。
#
# 为什么需要它：那道门在 CI 上从来没真跑过——runner 上没有 `D:/Minecraft/meta/libraries`，
# 三条用例一直红在同一句「这道门未验（不是通过）：缺少库 jar」。红的不是产品，是**输入缺失**。
# 跳过不等于验过，所以 CI 这侧把输入补上，而且只从**Mojang 官方 manifest**取。
#
# 唯一来源：`piston-meta.mojang.com` 的 version_manifest_v2 → 该版本的版本 json → 里面每条
# `libraries[].downloads.artifact` 自带 `path`/`sha1`/`size`/`url`。不从本机 `D:/Minecraft/**`
# 复制任何东西（那是只读引用，体积也会进缓存），也不从任何 Maven 镜像摸。
#
# 完整性：版本 json 先按 manifest 里登记的 sha1 核对；每个 jar 下完按版本 json 里登记的 sha1 核对，
# 不一致就打印期望值与实际值并失败。
#
# 为什么 pin 坐标而不是「取 manifest 里所有的库」：门禁只认这三份坐标，多下一堆没用。
# 但**版本号不在这里猜**——pin 的三条坐标必须能在 manifest 里找到，找不到就失败并打出 manifest
# 里该构件实际是什么版本，这样上游换版本时我们看到的是一句点名的话，而不是一个「文件不存在」。
#
# 用法：
#   bash scripts/fetch-mc-libraries.sh --into <目录> [--version 1.20.1] [--refresh]
#   bash scripts/fetch-mc-libraries.sh --version 1.20.1 --fingerprint-only   # 只算缓存键，不下载
# 输出：每件一行 `MC_LIBRARY coord=… path=… sha1=… bytes=… state=downloaded|cached`，
#       末尾 `MC_LIBRARIES ok version=… fingerprint=… into=… count=…`；
#       失败即 `MC_LIBRARIES_FAILED kind=… …` 退出 3（用法错退出 2）。
set -uo pipefail

PY=${PYTHON:-python}
command -v "$PY" >/dev/null 2>&1 || { PY=python3; }
command -v "$PY" >/dev/null 2>&1 || { echo "找不到 python（用 PYTHON 指一个）" >&2; exit 2; }

exec "$PY" - "$@" <<'PYTHON'
import hashlib, json, os, sys, urllib.request

MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
USAGE = "用法: fetch-mc-libraries.sh --into <目录> [--version 1.20.1] [--refresh] | --version <v> --fingerprint-only"

# 门禁认的三条坐标（与 HostNamespaceOwnershipTest#libraryJars 一一对应）。
# datafixerupper 一个 jar 同时提供 com.mojang.serialization 与 com.mojang.datafixers 两个前缀。
REQUIRED = [
    ("brigadier", "com.mojang:brigadier:1.1.8"),
    ("datafixerupper", "com.mojang:datafixerupper:6.0.8"),
    ("authlib", "com.mojang:authlib:4.0.43"),
]


def fail(kind, detail):
    print("MC_LIBRARIES_FAILED kind=%s %s" % (kind, detail))
    sys.exit(3)


def parse(argv):
    options = {"into": None, "version": "1.20.1", "refresh": False, "fingerprint_only": False}
    position = 0
    while position < len(argv):
        token = argv[position]
        if token == "--into" and position + 1 < len(argv):
            options["into"] = argv[position + 1]; position += 2
        elif token == "--version" and position + 1 < len(argv):
            options["version"] = argv[position + 1]; position += 2
        elif token == "--refresh":
            options["refresh"] = True; position += 1
        elif token == "--fingerprint-only":
            options["fingerprint_only"] = True; position += 1
        else:
            print(USAGE)
            sys.exit(2)
    if not options["fingerprint_only"] and not options["into"]:
        print(USAGE)
        sys.exit(2)
    return options


def read_url(url):
    request = urllib.request.Request(url, headers={"User-Agent": "unimute-mc-libraries/1"})
    try:
        with urllib.request.urlopen(request, timeout=120) as response:
            return response.read()
    except Exception as error:  # 网络/404/超时都归同一档：拿不到就是没拿到，不许拿别的东西顶上
        fail("fetch", "url=%s error=%s" % (url, error))


def sha1_of(data):
    return hashlib.sha1(data).hexdigest()


def version_json(options):
    manifest_url = os.environ.get("UNIMUTE_MC_MANIFEST_URL", MANIFEST)
    manifest = json.loads(read_url(manifest_url).decode("utf-8"))
    entry = next((v for v in manifest.get("versions", []) if v.get("id") == options["version"]), None)
    if entry is None:
        fail("version", "manifest 里没有 %s（来源 %s）" % (options["version"], manifest_url))
    raw = read_url(entry["url"])
    actual = sha1_of(raw)
    if actual != entry.get("sha1"):
        fail("version-sha1", "版本 json 与 manifest 登记的 sha1 不一致 expected=%s actual=%s url=%s"
             % (entry.get("sha1"), actual, entry["url"]))
    return json.loads(raw.decode("utf-8")), actual


def artifact_of(document, name, coordinate):
    """在版本 json 里找坐标对应的 artifact；找不到就把该构件实际有的版本打出来。"""
    artifact_id, wanted_version = coordinate.split(":")[1], coordinate.split(":")[2]
    seen = []
    for library in document.get("libraries", []):
        parts = library.get("name", "").split(":")
        if len(parts) < 3:
            continue
        artifact = (library.get("downloads") or {}).get("artifact")
        if not artifact:
            continue
        if parts[1] == artifact_id:
            seen.append("%s:%s:%s" % (parts[0], parts[1], parts[2]))
            if parts[2] == wanted_version:
                return artifact
    if seen:
        fail("coordinate", "%s 不在 %s 的版本 json 里；该构件实际是 %s"
             % (coordinate, name, ", ".join(sorted(set(seen)))))
    fail("coordinate", "%s 不在 %s 的版本 json 里；该构件一条都没有" % (coordinate, name))


def main():
    options = parse(sys.argv[1:])
    document, fingerprint = version_json(options)
    if options["fingerprint_only"]:
        print(fingerprint)
        return

    into = options["into"]
    count = 0
    for name, coordinate in REQUIRED:
        artifact = artifact_of(document, options["version"], coordinate)
        # 布局按 Maven 的相对路径拼，分隔符一律用 `/`：Windows 上也一样（java 认得到），
        # 而 `os.path.join` 会把 `/` 和 `\` 混在一格里，读的人分不清它到底指哪儿。
        target = into.rstrip("/\\") + "/" + artifact["path"].replace("\\", "/")
        wanted = artifact["sha1"]
        state = "cached"
        payload = None
        if options["refresh"] or not (os.path.isfile(target) and sha1_of(open(target, "rb").read()) == wanted):
            payload = read_url(artifact["url"])
            got = sha1_of(payload)
            if got != wanted:
                fail("sha1", "coord=%s expected=%s actual=%s url=%s"
                     % (coordinate, wanted, got, artifact["url"]))
            state = "downloaded"
        if payload is not None:
            os.makedirs(os.path.dirname(target), exist_ok=True)
            with open(target, "wb") as handle:
                handle.write(payload)
        size = os.path.getsize(target)
        if size == 0:
            fail("empty", "coord=%s path=%s 下出来是空文件" % (coordinate, target))
        # 落地之后再从磁盘读一遍算 sha1：这一行是给人复核的，不是复述 `wanted`。
        # 「这段代码说它比对过了」与「磁盘上这份文件的 sha1 就是登记值」是两件事，
        # 只有后者能贴进报告。缓存命中那条路径也走这里，所以 `state=cached` 同样带 actual。
        actual = sha1_of(open(target, "rb").read())
        if actual != wanted:
            fail("sha1", "coord=%s expected=%s actual=%s path=%s"
                 % (coordinate, wanted, actual, target))
        print("MC_LIBRARY coord=%s path=%s sha1=%s actual=%s check=ok bytes=%d state=%s"
              % (coordinate, target, wanted, actual, size, state))
        count += 1
    print("MC_LIBRARIES ok version=%s fingerprint=%s into=%s count=%d"
          % (options["version"], fingerprint, into, count))


main()
PYTHON
