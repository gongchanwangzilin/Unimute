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
# **平台是数据，不是分支**：rules 用 os.name（windows/linux/osx）、natives 构件名里带
# `natives-<os>[-<arch>]`。主机是哪个平台由 `sys.platform` + `platform.machine()` 翻译一次，
# 第一行 `FETCH_HOST …` 原样打印这次选了哪套词。要在另一套词上验同一条路径，用
# `UNIMUTE_FETCH_PLATFORM=<os>/<arch>` 覆盖（用例脚本就是这么把两个平台都跑一遍的）。
#
# 素材只落**索引**，对象由 `scripts/fetch-asset-objects.sh` 落（默认去掉音频那 520 MiB）。
#
# 用法：
#   bash scripts/fetch-vanilla-profile.sh --meta <meta 目录> [--version 1.21.1] [--refresh-manifest]
# 输出：每个文件一行，末尾一行 `FETCH_OK …`；任何一件失败即 `FETCH_FAILED …` 并以 3 退出。
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)

PY=${PYTHON:-python}
command -v "$PY" >/dev/null 2>&1 || { echo "找不到 python（用 PYTHON 指一个）" >&2; exit 2; }

exec "$PY" - "$@" <<'PYTHON'
import hashlib, io, json, os, platform, sys, urllib.request, zipfile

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


# 平台判据是**数据**，不是分支。Mojang 的 rules 用 os.name ∈ {windows, linux, osx} 选条目，
# natives 构件名里带 `natives-<os>[-<arch>]`。所以这里只做两件事：
#   ① 把**运行这个脚本的主机**翻译成这两套词（下面三张表，唯一一处平台知识）；
#   ② 按词表过滤 rules 与构件名。
# 写死 windows 的后果：Linux 上 natives 目录一个文件都没有，LWJGL 起不来，而报出来的是
# 「加载器没起来」——把「我们的脚本只认一个平台」记成了产品缺陷。
RULE_OS = {"win32": "windows", "linux": "linux", "darwin": "osx"}
NATIVES_PREFIX = {"windows": "natives-windows", "linux": "natives-linux", "osx": "natives-macos"}
# 构件名后缀 → 架构词。空后缀是「这个 OS 的默认架构」，历史上就是 x86_64。
ARCH_SUFFIX = {"": "x86_64", "-64": "x86_64", "-32": "x86",
               "-x86": "x86", "-arm64": "arm64", "-arm32": "arm32"}
# 内核/JVM 给出的架构词 → 上面那张表用的架构词。
ARCH_OF_MACHINE = {"x86_64": "x86_64", "amd64": "x86_64", "i386": "x86", "i686": "x86", "x86": "x86",
                   "aarch64": "arm64", "arm64": "arm64", "armv7l": "arm32", "armv8l": "arm32"}


def host_platform():
    """主机 → (os.name, natives 前缀, 架构词, 来源)。只在这里算一次，别处一律用算出来的值。

    平台判据是**可注入的依赖**（`UNIMUTE_FETCH_PLATFORM=os/arch`）：不然「Linux 分支选不选得中」这件事
    只能在 Linux 上验，而 Windows 机器上一辈子测不到那半条路径——那正是这条缺口存在的方式。
    """
    override = (os.environ.get("UNIMUTE_FETCH_PLATFORM") or "").strip()
    if override:
        parts = override.split("/")
        known_arches = sorted(set(ARCH_SUFFIX.values()))
        if len(parts) != 2 or parts[0] not in NATIVES_PREFIX or parts[1] not in known_arches:
            fail("platform", "UNIMUTE_FETCH_PLATFORM 只认 <os>/<arch>（os ∈ %s，arch ∈ %s），收到 %r"
                 % (sorted(NATIVES_PREFIX), known_arches, override))
        return parts[0], NATIVES_PREFIX[parts[0]], parts[1], "override"
    if sys.platform not in RULE_OS:
        fail("platform", "没有 %r 平台的原生库词表（认识的是 %s）" % (sys.platform, sorted(RULE_OS)))
    machine = (platform.machine() or "").lower()
    if machine not in ARCH_OF_MACHINE:
        fail("arch", "认不出主机架构 %r（认识的是 %s）" % (machine, sorted(ARCH_OF_MACHINE)))
    os_name = RULE_OS[sys.platform]
    return os_name, NATIVES_PREFIX[os_name], ARCH_OF_MACHINE[machine], "host"


HOST_OS, HOST_NATIVES, HOST_ARCH, HOST_SOURCE = host_platform()


def allowed_for_host(entry):
    """Mojang 的 rules：没有 rules 就是通用；有 rules 时按主机的 os.name 判。"""
    rules = entry.get("rules")
    if not rules:
        return True
    verdict = False
    for rule in rules:
        condition = rule.get("os") or {}
        if condition and condition.get("name") != HOST_OS:
            continue
        verdict = rule.get("action") == "allow"
    return verdict


def natives_arch_of(label):
    """构件名/分类器名里的架构词；不是本机 OS 的 natives 就返回 None，认不出后缀返回 "unknown"。

    必须同时看「哪个 OS」与「哪个架构」：natives 目录是**平铺一层**，不同架构里同名，
    后解包的会盖掉先解包的——实测 1.21.1 里有 `natives-windows`、`-arm64`、`-x86` 三份，
    全解出来之后躺在目录里的是 arm64 的 `lwjgl.dll`，在 x64 上就是启动即崩。
    判据是构件名，不是解包顺序；而「认不出的后缀」必须报出来，不许当成「不是我的」静默跳过。
    """
    position = label.find(HOST_NATIVES)
    if position < 0:
        return None
    return ARCH_SUFFIX.get(label[position + len(HOST_NATIVES):], "unknown")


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
    print("FETCH_HOST platform=%s source=%s os_name=%s natives=%s arch=%s"
          % (sys.platform, HOST_SOURCE, HOST_OS, HOST_NATIVES, HOST_ARCH))
    meta = options["meta"]
    version = options["version"]
    manifest_path = os.path.join(meta, "versions", "manifest_v2.json")
    if options["refresh"] or not os.path.isfile(manifest_path):
        fetch(MANIFEST_URL, manifest_path)
    manifest = json.load(io.open(manifest_path, encoding="utf-8"))
    entry = next((item for item in manifest.get("versions", []) if item.get("id") == version), None)
    if entry is None:
        fail("manifest", "清单里没有版本 %s（清单 %d 条）" % (version, len(manifest.get("versions", []))))

    counters = {"skipped": [], "downloaded": [], "replaced": [], "natives": 0, "natives_other_arch": []}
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
        if not allowed_for_host(library):
            continue
        downloads = library.get("downloads") or {}
        artifact = downloads.get("artifact")
        if artifact and artifact.get("path"):
            artifact_path = os.path.join(meta, "libraries", artifact["path"])
            place("library", artifact["url"], artifact_path, artifact["sha1"], counters)
            # 1.21 起 LWJGL 的 natives 是**独立构件**（`org.lwjgl:lwjgl:3.3.3:natives-linux`），
            # 不再是 `downloads.classifiers` 里的条目；两种形态都按构件名认、都解包。
            arch = natives_arch_of(library.get("name") or "")
            if arch == "unknown":
                fail("natives", "认不出这个 natives 构件的架构后缀：%s" % library.get("name"))
            elif arch == HOST_ARCH:
                extract_natives(artifact_path, natives_dir, counters)
            elif arch is not None:
                counters["natives_other_arch"].append(library.get("name") or "")
        for key, extra in (downloads.get("classifiers") or {}).items():
            if not extra.get("path"):
                continue
            arch = natives_arch_of(key)
            if arch == "unknown":
                fail("natives", "认不出这个 natives 分类器的架构后缀：%s" % key)
            if arch != HOST_ARCH:
                if arch is not None:
                    counters["natives_other_arch"].append(key)
                continue
            classifier_path = os.path.join(meta, "libraries", extra["path"])
            place("library-natives", extra["url"], classifier_path, extra["sha1"], counters)
            extract_natives(classifier_path, natives_dir, counters)

    index = profile.get("assetIndex") or {}
    if index.get("id") and index.get("url"):
        place("assets-index", index["url"], os.path.join(meta, "assets", "indexes", index["id"] + ".json"),
              index["sha1"], counters)

    print("FETCH_NATIVES host=%s/%s natives=%s files=%d other_arch=%d%s"
          % (HOST_OS, HOST_ARCH, HOST_NATIVES, counters["natives"], len(counters["natives_other_arch"]),
             (" skipped=" + ",".join(counters["natives_other_arch"])) if counters["natives_other_arch"] else ""))
    print("FETCH_OK version=%s mainClass=%s java=%s host=%s/%s downloaded=%d skipped=%d replaced=%d natives_files=%d"
          % (version, main_class, (profile.get("javaVersion") or {}).get("majorVersion"),
             HOST_OS, HOST_ARCH, len(counters["downloaded"]), len(counters["skipped"]),
             len(counters["replaced"]), counters["natives"]))


main()
PYTHON
