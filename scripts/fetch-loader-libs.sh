#!/usr/bin/env bash
# 按版本 json 的 `libraries[]` 取回**整批**运行期库，Maven 布局落到一个目录里。
#
# 为什么需要它：dist smoke 里跑 loader 的 classpath 原来只喂了手工挑的几件，于是「我们的视野不全」
# 被报成 `CAPABILITY_GAP/MOD_CLASS_UNRESOLVED`（缺 `com.mojang.logging.LogUtils`、
# `com.google.common.collect.Lists`）——那正是最贵的一类假缺口：把我们的不全写成模组的债。
# 一件件补必然补不完，所以判据改成「一律照版本 json 全量喂，只是显式排除几类并在日志里出声」。
#
# 唯一真相是版本 json 本身（`libs/version-json/1.20.1-47.4.28.json`，Forge 1.20.1-47.4.28 的
# profile json 逐字节副本，sha256 钉在下面）。路径、sha1、字节数一律从它里面读，脚本里不写版本号。
#
# 排除规则（每排除一条都打 `library-skip name=… reason=…`，一条都不静默）：
#   refused-loader    加载器自身的东西（`net.minecraftforge:*`、`cpw.mods:*`、`net.fabricmc:*`、
#                     `org.spongepowered:mixin:*`、`com.mojang:forge`）——与 `LoaderMain#REFUSED_LIBRARY_PREFIXES`
#                     同一张名单。上游加载器只是输入格式，不许进运行期 classpath。
#   natives           纯原生库（构件名里带 `-natives`），只有 .so/.dll，没有类；
#   classifier        带分类器的条目（`:natives-linux`、`:linux-x86_64` 这类原生绑定）；
#   duplicate-version 同一个 group:artifact 有多个版本时只留最高版本（两份同名类在 classpath 上谁先谁赢，
#                     而「谁先」是文件名的字典序，不是任何人的决定）；
#   no-artifact       json 里没有可下载条目（`downloads.artifact` 为空且坐标推不出路径）。
#
# 用法：
#   bash scripts/fetch-loader-libs.sh --into <目录> [--version-json <json>] [--refresh]
# 输出：每件一行 `library name=… path=… sha1=… bytes=… state=downloaded|cached`；
#       每条排除 `library-skip name=… reason=…`；末尾 `LOADER_LIBS ok entries=… downloaded=… cached=… skipped=… …`。
#       失败即 `LOADER_LIBS_FAILED kind=… …` 退出 3（用法错退出 2）。
set -uo pipefail

PY=${PYTHON:-python}
command -v "$PY" >/dev/null 2>&1 || { PY=python3; }
command -v "$PY" >/dev/null 2>&1 || { echo "找不到 python（用 PYTHON 指一个）" >&2; exit 2; }

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/.." && pwd)
# 路径形态：python 在 Windows 上不认 Git Bash 的 `/c/…`、`/tmp/…`。有 `cygpath` 就把仓库根、
# 以及 `--into` / `--version-json` 的值换成原生形态；Linux/CI 上没有它，原样用（见 loader-dist.sh 同一条）。
if command -v cygpath >/dev/null 2>&1; then
  REPO=$(cygpath -w "$REPO")
fi
export LOADER_LIBS_REPO="$REPO"

ARGS=()
while [ $# -gt 0 ]; do
  case "$1" in
    --into|--version-json)
      ARGS+=("$1"); shift
      if [ $# -gt 0 ]; then
        value=$1
        if command -v cygpath >/dev/null 2>&1 && [ "${value#/}" != "$value" ]; then
          value=$(cygpath -w "$value")
        fi
        ARGS+=("$value"); shift
      fi
      ;;
    *)
      ARGS+=("$1"); shift
      ;;
  esac
done

exec "$PY" - "${ARGS[@]+"${ARGS[@]}"}" <<'PYTHON'
import hashlib, json, os, re, sys, urllib.request

REPO = os.environ["LOADER_LIBS_REPO"]
DEFAULT_JSON = os.path.join(REPO, "libs", "version-json", "1.20.1-47.4.28.json")
# 版本 json 的内容指纹：换一份 json 就是换一批库，名字一样也要能看出来。
PINNED_JSON_SHA256 = "a3bf032626c7ec0841a72ce05cbc1bf2120d986aa4496e402685c2d5a92aa932"

# 与 `LoaderMain#REFUSED_LIBRARY_PREFIXES` 同一张名单：上游加载器只是输入格式，不进运行期。
REFUSED_PREFIXES = (
    "net.minecraftforge:", "cpw.mods:", "net.fabricmc:",
    "org.spongepowered:mixin:", "com.mojang:forge",
)

USAGE = ("用法: fetch-loader-libs.sh --into <目录> [--version-json <json>] [--refresh] "
         "| --version-json <json> --fingerprint-only")


def fail(kind, detail):
    print("LOADER_LIBS_FAILED kind=%s %s" % (kind, detail))
    sys.exit(3)


def parse(argv):
    options = {"into": None, "json": DEFAULT_JSON, "refresh": False, "fingerprint_only": False}
    position = 0
    while position < len(argv):
        token = argv[position]
        if token == "--into" and position + 1 < len(argv):
            options["into"] = argv[position + 1]; position += 2
        elif token == "--version-json" and position + 1 < len(argv):
            options["json"] = argv[position + 1]; position += 2
        elif token == "--refresh":
            options["refresh"] = True; position += 1
        elif token == "--fingerprint-only":
            options["fingerprint_only"] = True; position += 1
        elif token in ("-h", "--help"):
            print(USAGE); sys.exit(2)
        else:
            print(USAGE); sys.exit(2)
    return options


def sha256_of(path, chunk=1 << 20):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        while True:
            block = handle.read(chunk)
            if not block:
                break
            digest.update(block)
    return digest.hexdigest()


def sha1_of(path, chunk=1 << 20):
    digest = hashlib.sha1()
    with open(path, "rb") as handle:
        while True:
            block = handle.read(chunk)
            if not block:
                break
            digest.update(block)
    return digest.hexdigest()


def coordinate_parts(name):
    """`group:artifact:version[:classifier][@ext]` → (group, artifact, version, classifier, ext)。"""
    core, _, ext = name.partition("@")
    parts = core.split(":")
    group = parts[0] if len(parts) > 0 else ""
    artifact = parts[1] if len(parts) > 1 else ""
    version = parts[2] if len(parts) > 2 else ""
    classifier = parts[3] if len(parts) > 3 else None
    return group, artifact, version, classifier, (ext or "jar")


def maven_path_of(name):
    group, artifact, version, classifier, ext = coordinate_parts(name)
    if not (group and artifact and version):
        return ""
    leaf = "%s-%s%s.%s" % (artifact, version, ("-" + classifier) if classifier else "", ext)
    return "/".join(group.split(".") + [artifact, version, leaf])


def version_key(version):
    """粗略的 Maven 版本序：数字段按数值比，其余按字典序。只用来在同名构件里挑最高版本。"""
    tokens = re.split(r"[.\-_+]", version)
    key = []
    for token in tokens:
        key.append((0, int(token), "") if token.isdigit() else (1, 0, token))
    return key


def main(argv):
    options = parse(argv)
    json_path = options["json"]
    if not os.path.isfile(json_path):
        fail("version-json-missing", "找不到 %s" % json_path)
    json_sha = sha256_of(json_path)
    print("LOADER_LIBS_JSON path=%s sha256=%s pinned=%s"
          % (os.path.basename(json_path), json_sha, "match" if json_sha == PINNED_JSON_SHA256 else "MISMATCH"))
    if json_sha != PINNED_JSON_SHA256:
        fail("version-json-pin", "%s 的 sha256=%s，钉的是 %s" % (json_path, json_sha, PINNED_JSON_SHA256))
    if options["fingerprint_only"]:
        sys.exit(0)
    into = options["into"]
    if not into:
        print(USAGE)
        sys.exit(2)

    try:
        with open(json_path, "rb") as handle:
            libraries = json.load(handle).get("libraries", [])
    except ValueError as broken:
        fail("version-json-parse", "%s: %s" % (json_path, broken))

    kept = []
    skipped = {}
    by_artifact = {}
    for library in libraries:
        name = library.get("name", "")
        if not name:
            skipped.setdefault("no-artifact", []).append(("<unnamed>", "坐标就是空的"))
            continue
        if name.startswith(REFUSED_PREFIXES):
            skipped.setdefault("refused-loader", []).append((name, "加载器自身的制品，不进运行期 classpath"))
            continue
        group, artifact, version, classifier, _ext = coordinate_parts(name)
        if "natives" in artifact:
            skipped.setdefault("natives", []).append((name, "纯原生库，没有类"))
            continue
        if classifier:
            skipped.setdefault("classifier", []).append((name, "分类器条目（: %s）" % classifier))
            continue
        artifact_download = library.get("downloads", {}).get("artifact") or {}
        relative = artifact_download.get("path") or maven_path_of(name)
        url = artifact_download.get("url", "")
        size = artifact_download.get("size")
        sha1 = artifact_download.get("sha1", "")
        if not relative or not url or not sha1 or size is None:
            skipped.setdefault("no-artifact", []).append(
                (name, "downloads.artifact 缺 path/url/sha1/size，坐标也推不出完整路径"))
            continue
        by_artifact.setdefault((group, artifact), []).append(
            (version, name, relative, url, sha1, size))

    for (group, artifact), entries in by_artifact.items():
        entries.sort(key=lambda item: version_key(item[0]))
        highest = entries[-1]
        kept.append(highest)
        for version, name, _relative, _url, _sha1, _size in entries[:-1]:
            skipped.setdefault("duplicate-version", []).append(
                (name, "同构件已有更高版本 %s（只留它）" % highest[1]))

    os.makedirs(into, exist_ok=True)
    downloaded = 0
    cached = 0
    non_jar = 0
    total_bytes = 0
    for version, name, relative, url, sha1, size in sorted(kept, key=lambda item: item[2]):
        target = os.path.join(into, *relative.split("/"))
        total_bytes += int(size)
        if (not options["refresh"] and os.path.isfile(target)
                and os.path.getsize(target) == int(size) and sha1_of(target) == sha1):
            cached += 1
            print("library name=%s path=%s sha1=%s bytes=%s state=cached" % (name, relative, sha1, size))
            continue
        os.makedirs(os.path.dirname(target), exist_ok=True)
        request = urllib.request.Request(url, headers={"User-Agent": "unimute-loader-libs/1"})
        try:
            with urllib.request.urlopen(request, timeout=60) as response, open(target, "wb") as handle:
                while True:
                    block = response.read(1 << 20)
                    if not block:
                        break
                    handle.write(block)
        except Exception as failure:  # 下载失败是环境故障：报出 URL 与原因，不带红往下跑
            fail("library-download", "name=%s url=%s reason=%s" % (name, url, failure))
        got_size = os.path.getsize(target)
        got_sha1 = sha1_of(target)
        if got_size != int(size) or got_sha1 != sha1:
            fail("library-pin", "name=%s 期望 sha1=%s bytes=%s，实际 sha1=%s bytes=%s"
                 % (name, sha1, size, got_sha1, got_size))
        downloaded += 1
        print("library name=%s path=%s sha1=%s bytes=%s state=downloaded" % (name, relative, sha1, size))

    # 不是 `.jar` 的条目（实测 mcp_config 给的是 `.zip`）：照样按 pin 取回，但**不进 classpath**——
    # 它不装类。这条计数写在汇总里，`classpath-libs` 与 `entries` 差几就必须能被它解释。
    for version, name, relative, url, sha1, size in sorted(kept, key=lambda item: item[2]):
        if relative.endswith(".jar"):
            continue
        non_jar += 1
        print("library-nonjar name=%s path=%s note=不进 classpath（不装类）" % (name, relative))

    skipped_total = 0
    for reason in sorted(skipped):
        for name, detail in skipped[reason]:
            skipped_total += 1
            print("library-skip name=%s reason=%s detail=%s" % (name, reason, detail))

    print("LOADER_LIBS ok entries=%d downloaded=%d cached=%d non-jar=%d skipped=%d skipped.refused-loader=%d "
          "skipped.natives=%d skipped.classifier=%d skipped.duplicate-version=%d skipped.no-artifact=%d "
          "bytes=%d into=%s"
          % (len(kept), downloaded, cached, non_jar, skipped_total,
             len(skipped.get("refused-loader", [])), len(skipped.get("natives", [])),
             len(skipped.get("classifier", [])), len(skipped.get("duplicate-version", [])),
             len(skipped.get("no-artifact", [])), total_bytes, into))


main(sys.argv[1:])
PYTHON
