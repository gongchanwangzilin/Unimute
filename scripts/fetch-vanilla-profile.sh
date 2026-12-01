#!/usr/bin/env bash
# 从 Mojang 官方清单落地一份**原版** profile（json + client jar + libraries + natives + assets 索引）。
#
# 为什么需要它：引导链只许拿原版 profile 当入口（`requireVanillaProfile`），第三方加载器的 profile
# 只能当 libraries 清单的数据源。而 meta 里往往只有 1.20.1 那一份——要摸 1.21 的引导链，
# 第一步就是**把原版 1.21.1 数据落地**，不是开口子让 Forge 的 profile 当入口。
#
# 取不到就停下报（`FETCH_FAILED kind=… url=… reason=…`，退出码 3）：缺一件库、sha1 对不上、
# 清单里没有这个版本，都算取不到；不写「大概能用」。
#
# 每个文件都按清单里的 sha1 核对；已经存在且 sha1 一致的跳过，并**报出跳过数**（`skipped=N`），
# 0 条跳过要说 0。下载只做 HTTP GET，不碰用户的 `D:/Minecraft/profiles/**`。
#
# 用法：
#   bash scripts/fetch-vanilla-profile.sh --meta <meta 目录> [--version 1.21.1] [--refresh-manifest]
# 输出：每个文件一行，末尾一行 `FETCH_OK …`；任何一件失败即 `FETCH_FAILED …` 并以 3 退出。
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)

PY=${PYTHON:-python}
command -v "$PY" >/dev/null 2>&1 || { echo "找不到 python（用 PYTHON 指一个）" >&2; exit 2; }

exec "$PY" - "$@" <<'PYTHON'
import hashlib, io, json, os, sys, urllib.request, zipfile

MANIFEST_URL = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"


def fail(kind, detail, url=""):
    print("FETCH_FAILED kind=%s%s %s" % (kind, (" url=" + url) if url else "", detail))
    sys.exit(3)


def parse(argv):
    options = {"meta": None, "version": "1.21.1", "refresh": False}
    index = 0
    while index < len(argv):
        token = argv[index]
        if token == "--meta" and index + 1 < len(argv):
            options["meta"] = argv[index + 1]; index += 2
        elif token == "--version" and index + 1 < len(argv):
            options["version"] = argv[index + 1]; index += 2
        elif token == "--refresh-manifest":
            options["refresh"] = True; index += 1
        else:
            print("用法: fetch-vanilla-profile.sh --meta <meta 目录> [--version 1.21.1] [--refresh-manifest]")
            sys.exit(2)
    if not options["meta"]:
        print("用法: fetch-vanilla-profile.sh --meta <meta 目录> [--version 1.21.1] [--refresh-manifest]")
        sys.exit(2)
    return options


def fetch(url, target):
    """下载到 target；返回 sha1。HTTP 错误一律 fail，不吞。"""
    request = urllib.request.Request(url, headers={"User-Agent": "unimute-fetch/1"})
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            payload = response.read()
    except Exception as problem:                     # 网络层错误：URL + 原因一起报
        fail("download", repr(problem), url)
    os.makedirs(os.path.dirname(target), exist_ok=True)
    temporary = target + ".part"
    with open(temporary, "wb") as handle:
        handle.write(payload)
    os.replace(temporary, target)
    return hashlib.sha1(payload).hexdigest()


def sha1_of(path):
    digest = hashlib.sha1()
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def place(kind, url, path, expected, counters):
    """有则核对 sha1（一致就跳过），没有就下载；两种情况都必须 ends with expected sha1。"""
    if os.path.isfile(path) and sha1_of(path) == expected:
        counters["skipped"].append(kind)
        return
    if os.path.isfile(path):
        counters["replaced"].append(kind)
    actual = fetch(url, path)
    if actual != expected:
        fail("sha1", "%s 期望 %s 实际 %s -> %s" % (kind, expected, actual, path), url)
    counters["downloaded"].append(kind)
    print("FETCH kind=%s bytes=%d sha1=%s path=%s" % (kind, os.path.getsize(path), actual, path))


def allowed_for_windows(entry):
    """Mojang 的 rules：没有 rules 就是通用；有 rules 时按 os.name=windows 判。"""
    rules = entry.get("rules")
    if not rules:
        return True
    verdict = False
    for rule in rules:
        condition = rule.get("os") or {}
        if condition and condition.get("name") != "windows":
            continue
        verdict = rule.get("action") == "allow"
    return verdict


def right_arch(label):
    """只认 x64：我们的 natives 目录是**平铺一层**，arm64/x86 的 dll 同名，后解包的会盖掉先解包的。

    实测这一条：1.21.1 的 libraries 里有 `…:natives-windows`、`…:natives-windows-arm64`、
    `…:natives-windows-x86` 三份，全解出来之后目录里躺着的是 arm64 的 `lwjgl.dll`，
    在 x64 上就是启动即崩。判据是构件名，不是解包顺序。
    """
    return "-arm64" not in label and "-x86" not in label


def extract_natives(archive, natives_dir, counters):
    os.makedirs(natives_dir, exist_ok=True)
    extracted = 0
    with zipfile.ZipFile(archive) as bundle:
        for name in bundle.namelist():
            if not (name.endswith(".dll") or name.endswith(".so") or name.endswith(".dylib")):
                continue
            target = os.path.join(natives_dir, os.path.basename(name))
            with bundle.open(name) as source, open(target, "wb") as sink:
                sink.write(source.read())
            extracted += 1
    counters["natives"] += extracted
    print("FETCH kind=natives source=%s dll=%d dir=%s" % (os.path.basename(archive), extracted, natives_dir))


def main():
    options = parse(sys.argv[1:])
    meta = options["meta"]
    version = options["version"]
    manifest_path = os.path.join(meta, "versions", "manifest_v2.json")
    if options["refresh"] or not os.path.isfile(manifest_path):
        fetch(MANIFEST_URL, manifest_path)
    manifest = json.load(io.open(manifest_path, encoding="utf-8"))
    entry = next((item for item in manifest.get("versions", []) if item.get("id") == version), None)
    if entry is None:
        fail("manifest", "清单里没有版本 %s（清单 %d 条）" % (version, len(manifest.get("versions", []))))

    counters = {"skipped": [], "downloaded": [], "replaced": [], "natives": 0}
    version_dir = os.path.join(meta, "versions", version)
    json_path = os.path.join(version_dir, version + ".json")
    place("version-json", entry["url"], json_path, entry["sha1"], counters)
    profile = json.load(io.open(json_path, encoding="utf-8"))
    if profile.get("id") != version:
        fail("version-json", "json 里的 id 是 %r，不是 %r" % (profile.get("id"), version))
    main_class = profile.get("mainClass")
    if not main_class:
        fail("version-json", "json 里没有 mainClass：%s" % json_path)

    client = (profile.get("downloads") or {}).get("client")
    if client is None:
        fail("client", "json 里没有 downloads.client：%s" % json_path)
    client_path = os.path.join(version_dir, version + ".jar")
    place("client", client["url"], client_path, client["sha1"], counters)

    natives_dir = os.path.join(meta, "natives", version)
    for library in profile.get("libraries", []):
        if not allowed_for_windows(library):
            continue
        downloads = library.get("downloads") or {}
        artifact = downloads.get("artifact")
        if artifact and artifact.get("path"):
            artifact_path = os.path.join(meta, "libraries", artifact["path"])
            place("library", artifact["url"], artifact_path, artifact["sha1"], counters)
            # 1.21 起 LWJGL 的 natives 是**独立构件**（`org.lwjgl:lwjgl:3.3.3:natives-windows`），
            # 不再是 `downloads.classifiers` 里的条目；按构件名里的 natives-windows 认，两种形态都解包。
            label = library.get("name") or ""
            if ":natives-windows" in label and right_arch(label):
                extract_natives(artifact_path, natives_dir, counters)
        for key, extra in (downloads.get("classifiers") or {}).items():
            if "natives-windows" not in key or not right_arch(key) or not extra.get("path"):
                continue
            classifier_path = os.path.join(meta, "libraries", extra["path"])
            place("library-natives", extra["url"], classifier_path, extra["sha1"], counters)
            extract_natives(classifier_path, natives_dir, counters)

    index = profile.get("assetIndex") or {}
    if index.get("id") and index.get("url"):
        place("assets-index", index["url"], os.path.join(meta, "assets", "indexes", index["id"] + ".json"),
              index["sha1"], counters)

    print("FETCH_OK version=%s mainClass=%s java=%s downloaded=%d skipped=%d replaced=%d natives_dll=%d"
          % (version, main_class, (profile.get("javaVersion") or {}).get("majorVersion"),
             len(counters["downloaded"]), len(counters["skipped"]), len(counters["replaced"]),
             counters["natives"]))


main()
PYTHON
