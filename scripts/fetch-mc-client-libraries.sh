#!/usr/bin/env bash
# 取整套「客户端装配」所需的 Mojang 库：按版本 json 的 `libraries[]` 展开、按平台 rules 过滤、
# 逐件核 sha1 与字节数，落到**一个扁平目录**（所有 jar 在顶层，没有 Maven 层级）。
#
# 为什么需要它：`scripts/fetch-mc-libraries.sh` 按设计只取 3 条 pin 住的坐标（那是库类归属门禁的契约），
# 而装载面（`scripts/load-side-acceptance.sh` 的探针）要把整段装配跑起来，需要客户端整套库。
# 实测缺 `joptsimple/OptionSpec` 时 45 件里有 26 件 `NoClassDefFoundError` 而记 DID_NOT_RUN——
# 那是输入缺件，不是产品缺陷。
#
# **清单只从版本 json 的 `libraries[]` 来，不从报错里凑。** 按报错补一件就会永远撞下一件。
#
# 规则（Mojang 版本 json 的 rules 语义，只实现我们需要的两维）：
#   * 没有 rules           -> 允许
#   * 有 rules             -> 从「不允许」开始，按出现顺序逐条判：匹配的规则把状态改成它的 action
#   * 匹配 = os.name 与本机一致（linux/windows/osx），且（若写了）os.arch、os.version 正则也匹配
#   * 带 "features" 的规则一律视为不匹配（我们不启用 demo / 自定义分辨率这类特性）
#   * 只有 `downloads.artifact` 的条目才取；原生分类器（`downloads.classifiers`）不取
#
# 自校验：**declared（json 里允许的条数）必须等于 resolved（校验通过的 jar 数）**，不等就红，
# 并逐条打「缺哪个坐标 + 期望 sha1」。输入不全不许出读数——与 CI 里的 `CI_LEDGER_MISSING` 同一条原则。
#
# 用法：
#   bash scripts/fetch-mc-client-libraries.sh --version-json <json> --into <dir> [--dry-run]
# 输出：每件一行 `MC_CLIENT_LIB coord=… path=… sha1=… bytes=… state=downloaded|cached`；
#       末行 `MC_CLIENT_LIBS_OK declared=… resolved=… into=… version_json_sha256=…`；
#       失败 `MC_CLIENT_LIBS_FAILED kind=… …` 退出 3（用法错 2）。
set -uo pipefail

PY=${PYTHON:-python}
command -v "$PY" >/dev/null 2>&1 || { PY=python3; }
command -v "$PY" >/dev/null 2>&1 || { echo "MC_CLIENT_LIBS_FAILED kind=python-missing" >&2; exit 2; }

VERSION_JSON=""
INTO=""
DRY=0
while [ $# -gt 0 ]; do
    case "$1" in
        --version-json) VERSION_JSON=${2:-}; shift 2 ;;
        --into) INTO=${2:-}; shift 2 ;;
        --dry-run) DRY=1; shift ;;
        -h|--help) sed -n '2,32p' "$0"; exit 0 ;;
        *) echo "MC_CLIENT_LIBS_FAILED kind=usage unknown-option=$1" >&2; exit 2 ;;
    esac
done
[ -n "$VERSION_JSON" ] || { echo "MC_CLIENT_LIBS_FAILED kind=usage detail=--version-json-missing" >&2; exit 2; }
[ -f "$VERSION_JSON" ] || { echo "MC_CLIENT_LIBS_FAILED kind=input detail=version-json-absent path=$VERSION_JSON" >&2; exit 3; }
[ -n "$INTO" ] || { echo "MC_CLIENT_LIBS_FAILED kind=usage detail=--into-missing" >&2; exit 2; }

"$PY" - "$VERSION_JSON" "$INTO" "$DRY" <<'PY'
import hashlib
import json
import os
import platform
import re
import sys
import urllib.request

version_json, into, dry = sys.argv[1], sys.argv[2], sys.argv[3] == "1"

def fail(kind, detail):
    print("MC_CLIENT_LIBS_FAILED kind=%s %s" % (kind, detail), file=sys.stderr)
    sys.exit(3)

def digest_of(path, algorithm):
    digest = hashlib.new(algorithm)
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()

def sha256_of(path):
    return digest_of(path, "sha256")

def sha1_of(path):
    return digest_of(path, "sha1")

if sys.platform.startswith("win"):
    os_name = "windows"
elif sys.platform == "darwin":
    os_name = "osx"
else:
    os_name = "linux"
machine = platform.machine().lower()
os_arch = "x86" if machine in ("x86", "i386", "i686") else machine

def rule_matches(rule):
    if "features" in rule:
        return False
    spec = rule.get("os")
    if not spec:
        return True
    if spec.get("name") and spec["name"] != os_name:
        return False
    if spec.get("arch") and spec["arch"] != os_arch:
        return False
    pattern = spec.get("version")
    if pattern and not re.search(pattern, platform.release()):
        return False
    return True

def allowed(library):
    rules = library.get("rules")
    if not rules:
        return True
    state = False
    for rule in rules:
        if rule_matches(rule):
            state = rule.get("action") == "allow"
    return state

document = json.load(open(version_json, encoding="utf-8"))
json_sha = sha256_of(version_json)
declared = []
for library in document.get("libraries", []):
    if not allowed(library):
        continue
    artifact = (library.get("downloads") or {}).get("artifact")
    if not artifact or not artifact.get("url"):
        continue
    declared.append((library.get("name", "?"), artifact["path"], artifact.get("sha1", ""),
                     int(artifact.get("size", -1)), artifact["url"]))

if dry:
    print("MC_CLIENT_LIBS_DRY declared=%d os=%s arch=%s version_json_sha256=%s"
          % (len(declared), os_name, os_arch, json_sha))
    for coord, path, sha1, size, _url in declared[:5]:
        print("  %s -> %s" % (coord, path))
    sys.exit(0)

os.makedirs(into, exist_ok=True)
resolved = 0
missing = []
for coord, path, sha1, size, url in declared:
    name = os.path.basename(path)
    target = os.path.join(into, name)
    state = "cached"
    if not (os.path.isfile(target) and os.path.getsize(target) == size and (not sha1 or sha1_of(target) == sha1)):
        state = "downloaded"
        request = urllib.request.Request(url, headers={"User-Agent": "unimute-mc-client-libs/1"})
        with urllib.request.urlopen(request, timeout=120) as response, open(target, "wb") as handle:
            handle.write(response.read())
    got_size = os.path.getsize(target)
    if size >= 0 and got_size != size:
        missing.append((coord, sha1, "size expected=%d actual=%d" % (size, got_size)))
        continue
    if sha1 and sha1_of(target) != sha1:
        missing.append((coord, sha1, "sha1 mismatch"))
        continue
    resolved += 1
    print("MC_CLIENT_LIB coord=%s path=%s sha1=%s bytes=%d state=%s" % (coord, path, sha1, got_size, state))

if resolved != len(declared):
    for coord, sha1, why in missing:
        print("  missing %s sha1=%s %s" % (coord, sha1, why), file=sys.stderr)
    fail("count", "declared=%d resolved=%d" % (len(declared), resolved))
print("MC_CLIENT_LIBS_OK declared=%d resolved=%d into=%s version_json_sha256=%s"
      % (len(declared), resolved, into, json_sha))
PY
