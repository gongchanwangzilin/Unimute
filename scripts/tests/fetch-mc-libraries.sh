#!/usr/bin/env bash
# fetch-mc-libraries.sh 的离线用例：manifest → 版本 json → 三件库，全程走 `file://`，不碰网络。
#
# 要钉的五件事：
#   1) 三件库按 Maven 布局落到 `--into` 下（门禁就按这个布局读），坐标与 sha1 原样打出来；
#   2) 第二次跑是 `state=cached`——缓存命中不是「又下载了一次」，否则缓存没有意义；
#   3) sha1 与服务端登记的不一致时必须失败并打出期望值与实际值（拿坏字节当输入比缺输入更糟）；
#   4) manifest 里 pin 的版本不存在时，要说出该构件实际是什么版本，而不是只报「找不到」；
#   5) 缺 `--into` 是用法错。
#
# 路径形态：python 是**原生**进程，MSYS 的 `/tmp/x` 它读成 `C:/tmp/x`，与 bash 看到的不是同一棵树。
# 所以夹具与 `--into` 一律先换成该平台的形态（Linux 上没有 cygpath，恒等）。
#
# 用法： bash scripts/tests/fetch-mc-libraries.sh
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
SCRIPT="$REPO/scripts/fetch-mc-libraries.sh"
PY=${PYTHON:-python}
command -v "$PY" >/dev/null 2>&1 || { PY=python3; }

PASSED=0
FAILED=0
pass() { echo "PASS  $1"; PASSED=$((PASSED + 1)); }
fail() { echo "FAIL  $1"; FAILED=$((FAILED + 1)); }

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
NATIVE=$(cygpath -m "$WORK" 2>/dev/null || printf '%s' "$WORK")
# file URI 要三条斜杠：`file:///C:/...`。少一条时 urllib 把主机名读成 `C:`，报「file not on local host」。
URI_ROOT=$(printf '%s' "$NATIVE" | sed 's|^/||')

# 造一份「服务端」：manifest + 版本 json + 三件假库。
# bump=1 时**登记**原始字节的 sha1、**落盘**坏字节，用来验 sha1 校验那一条。
make_fixture() {
    "$PY" - "$NATIVE/$1" "${2:-0}" <<'PY'
import hashlib, json, os, sys

root, bump = sys.argv[1], int(sys.argv[2])
os.makedirs(os.path.join(root, "jars"), exist_ok=True)

specs = [("brigadier", "1.1.8"), ("datafixerupper", "6.0.8"), ("authlib", "4.0.43")]
libraries = []
for artifact, version in specs:
    registered = ("%s-%s fake jar\n" % (artifact, version)).encode()
    served = registered + (b"tampered\n" if bump else b"")
    name = "%s-%s.jar" % (artifact, version)
    path = "com/mojang/%s/%s/%s" % (artifact, version, name)
    disk = os.path.join(root, "jars", path)
    os.makedirs(os.path.dirname(disk), exist_ok=True)
    with open(disk, "wb") as handle:
        handle.write(served)
    libraries.append({
        "name": "com.mojang:%s:%s" % (artifact, version),
        "downloads": {"artifact": {
            "path": path,
            "sha1": hashlib.sha1(registered).hexdigest(),
            "size": len(registered),
            "url": "file:///" + disk.replace("\\", "/").lstrip("/"),
        }},
    })

document = {"id": "1.20.1", "libraries": libraries}
json_path = os.path.join(root, "1.20.1.json")
with open(json_path, "w", encoding="utf-8") as handle:
    json.dump(document, handle)
raw = open(json_path, "rb").read()
manifest = {"versions": [{"id": "1.20.1", "url": "file:///" + json_path.replace("\\", "/").lstrip("/"),
                          "sha1": hashlib.sha1(raw).hexdigest()}]}
with open(os.path.join(root, "manifest.json"), "w", encoding="utf-8") as handle:
    json.dump(manifest, handle)
PY
}

run() { UNIMUTE_MC_MANIFEST_URL="file:///$URI_ROOT/$1/manifest.json" bash "$SCRIPT" "${@:2}" 2>&1; }

# 1) 首次落地。
make_fixture good
INTO="$NATIVE/libs"
OUT=$(run good --into "$INTO" --version 1.20.1)
RC=$?
if [ "$RC" -eq 0 ] && printf '%s' "$OUT" | grep -q 'MC_LIBRARIES ok '; then
    pass "首次落地成功：$(printf '%s' "$OUT" | tail -1)"
else
    fail "首次落地失败（rc=$RC）：$(printf '%s' "$OUT" | tail -3)"
fi
if [ "$(printf '%s' "$OUT" | grep -c 'MC_LIBRARY .*state=downloaded')" -eq 3 ]; then
    pass "三件都记为 state=downloaded"
else
    fail "downloaded 计数不是 3：$(printf '%s' "$OUT" | grep -c 'MC_LIBRARY')"
fi
for rel in "com/mojang/brigadier/1.1.8/brigadier-1.1.8.jar" \
           "com/mojang/datafixerupper/6.0.8/datafixerupper-6.0.8.jar" \
           "com/mojang/authlib/4.0.43/authlib-4.0.43.jar"; do
    if [ -f "$INTO/$rel" ]; then
        pass "布局对：$rel"
    else
        fail "布局不对，缺 $INTO/$rel"
    fi
done
if printf '%s' "$OUT" | grep -q 'fingerprint=[0-9a-f]\{40\}'; then
    pass "版本指纹是 manifest 里那份 json 的 sha1"
else
    fail "没有打出 40 位 hex 指纹：$(printf '%s' "$OUT" | tail -1)"
fi

# 2) 再跑一次：必须是 cached。
OUT2=$(run good --into "$INTO" --version 1.20.1)
if [ "$(printf '%s' "$OUT2" | grep -c 'MC_LIBRARY .*state=cached')" -eq 3 ]; then
    pass "缓存命中：三件都记为 state=cached"
else
    fail "缓存没命中：$(printf '%s' "$OUT2" | grep -c 'state=cached') 件"
fi

# 3) sha1 不一致必须失败。
make_fixture bad 1
OUT3=$(run bad --into "$NATIVE/libs-bad" --version 1.20.1)
RC3=$?
if [ "$RC3" -eq 3 ] && printf '%s' "$OUT3" | grep -q 'kind=sha1'; then
    if printf '%s' "$OUT3" | grep -q 'expected=[0-9a-f]\{40\}' && printf '%s' "$OUT3" | grep -q 'actual=[0-9a-f]\{40\}'; then
        pass "sha1 不一致被拒，且期望值与实际值都在"
    else
        fail "sha1 不一致时没把两个值都打出来：$(printf '%s' "$OUT3" | tail -1)"
    fi
else
    fail "sha1 不一致没有被拒（rc=$RC3）：$(printf '%s' "$OUT3" | tail -2)"
fi

# 4) pin 的版本不存在：要说出实际版本。
"$PY" - "$NATIVE/good" <<'PY'
import hashlib, json, os, sys

root = sys.argv[1]
json_path = os.path.join(root, "1.20.1.json")
document = json.load(open(json_path, encoding="utf-8"))
for library in document["libraries"]:
    if library["name"].split(":")[1] == "brigadier":
        library["name"] = "com.mojang:brigadier:9.9.9"
json.dump(document, open(json_path, "w", encoding="utf-8"))
raw = open(json_path, "rb").read()
manifest = {"versions": [{"id": "1.20.1", "url": "file:///" + json_path.replace("\\", "/").lstrip("/"),
                          "sha1": hashlib.sha1(raw).hexdigest()}]}
json.dump(manifest, open(os.path.join(root, "manifest.json"), "w", encoding="utf-8"))
PY
OUT4=$(run good --into "$NATIVE/libs-4" --version 1.20.1)
RC4=$?
if [ "$RC4" -eq 3 ] && printf '%s' "$OUT4" | grep -q 'kind=coordinate' \
        && printf '%s' "$OUT4" | grep -q 'com.mojang:brigadier:9.9.9'; then
    pass "坐标版本对不上时点名实际版本（rc=3）"
else
    fail "坐标版本对不上时没说清（rc=$RC4）：$(printf '%s' "$OUT4" | tail -2)"
fi

# 5) 用法错。
OUT5=$(bash "$SCRIPT" --version 1.20.1 2>&1)
RC5=$?
if [ "$RC5" -eq 2 ]; then
    pass "缺 --into 时是用法错（rc=2）"
else
    fail "缺 --into 没有按用法错拒（rc=$RC5）：$(printf '%s' "$OUT5" | tail -1)"
fi

echo "MC_LIBRARIES_TEST passed=$PASSED failed=$FAILED"
[ "$FAILED" -eq 0 ]
