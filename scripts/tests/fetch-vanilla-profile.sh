#!/usr/bin/env bash
# fetch-vanilla-profile.sh 的平台选择用例：**离线**跑，不碰网络，两个平台都能跑。
#
# 为什么要有它：这条缺口的形态是「Linux 上 natives 目录一个文件都没有」，而在 Windows 机器上
# 无论跑多少次脚本都看不到那半条路径。所以平台判据做成了可注入的依赖
# （UNIMUTE_FETCH_PLATFORM=os/arch），这里对同一份 profile 分别按 linux/x86_64 与 windows/x86_64
# 各跑一次，断言「解出来的是哪个平台的 natives」——正例与反例都在同一台机器上验。
#
# 用例：
#   1) linux/x86_64  → 解出 liblwjgl.so，且**没有** lwjgl.dll、没有 arm64 那一份；
#   2) windows/x86_64 → 解出 lwjgl.dll，且没有 liblwjgl.so；
#   3) 认不出的架构后缀（natives-linux-foo）→ FETCH_FAILED kind=natives，退出 3（不许静默跳过）；
#   4) 乱写的 UNIMUTE_FETCH_PLATFORM → FETCH_FAILED kind=platform，退出 3。
#
# 用法： bash scripts/tests/fetch-vanilla-profile.sh
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
SCRIPT="$REPO/scripts/fetch-vanilla-profile.sh"
PY=${PYTHON:-python}
command -v "$PY" >/dev/null 2>&1 || { PY=python3; }
command -v "$PY" >/dev/null 2>&1 || { echo "找不到 python" >&2; exit 2; }

# 工作目录用**混合形态**（Windows 上 C:/…，Linux 上原样）：脚本与夹具都是原生 python 进程，
# 它们不认 MSYS 的 /c/… 形态；而 MSYS 的 bash 认 C:/…。一种形态两个世界都对。
BASE=$(cygpath -m "$REPO" 2>/dev/null || printf '%s' "$REPO")
WORK="$BASE/.tmp-fetch-test-$$"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/meta/versions/1.20.1-test" "$WORK/meta/libraries" "$WORK/archives"

PASSED=0
FAILED=0
pass() { echo "PASS  $1"; PASSED=$((PASSED + 1)); }
fail() { echo "FAIL  $1"; FAILED=$((FAILED + 1)); }

# 一份**完整的**离线 profile：每个文件都预先落在 meta 里且 sha1 对得上，
# 于是 place() 只走「已存在且 sha1 一致 → 跳过」这条路，一次网络请求都不会发。
"$PY" - "$WORK" <<'PY'
import hashlib, io, json, os, sys, zipfile

work = sys.argv[1]
meta = os.path.join(work, "meta")

def sha1_of(path):
    return hashlib.sha1(open(path, "rb").read()).hexdigest()

def write(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as handle:
        handle.write(data)
    return {"url": "https://example.invalid/" + os.path.basename(path),
            "sha1": sha1_of(path), "size": len(data)}

def natives_zip(path, entries):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with zipfile.ZipFile(path, "w") as bundle:
        for name in entries:
            bundle.writestr(name, b"native-bytes-" + name.encode())
    return {"url": "https://example.invalid/" + os.path.basename(path),
            "sha1": sha1_of(path), "size": os.path.getsize(path)}

def artifact(name, path, payload):
    download = write(os.path.join(meta, "libraries", path), payload)
    return {"name": name, "downloads": {"artifact": dict(download, path=path)}}

def classifier(name, key, path, entries):
    download = natives_zip(os.path.join(meta, "libraries", path), entries)
    return {"name": name, "downloads": {"classifiers": {key: dict(download, path=path)}}}

libraries = [
    artifact("org.example:plain:1.0", "org/example/plain/1.0/plain-1.0.jar", b"plain-jar"),
    classifier("org.lwjgl:lwjgl:3.3.1", "natives-windows",
               "org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1-natives-windows.jar", ["lwjgl.dll"]),
    classifier("org.lwjgl:lwjgl:3.3.1", "natives-windows-arm64",
               "org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1-natives-windows-arm64.jar", ["lwjgl-arm64.dll"]),
    classifier("org.lwjgl:lwjgl:3.3.1", "natives-linux",
               "org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1-natives-linux.jar", ["liblwjgl.so"]),
    classifier("org.lwjgl:lwjgl:3.3.1", "natives-linux-arm64",
               "org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1-natives-linux-arm64.jar", ["liblwjgl-arm64.so"]),
]

client = write(os.path.join(meta, "versions", "1.20.1-test", "1.20.1-test.jar"), b"client-jar")
profile = {"id": "1.20.1-test", "mainClass": "net.minecraft.client.main.Main",
           "downloads": {"client": client}, "libraries": libraries}
version_json = os.path.join(meta, "versions", "1.20.1-test", "1.20.1-test.json")
io.open(version_json, "w", encoding="utf-8").write(json.dumps(profile))
manifest = {"versions": [{"id": "1.20.1-test", "url": "https://example.invalid/v.json",
                          "sha1": sha1_of(version_json)}]}
io.open(os.path.join(meta, "versions", "manifest_v2.json"), "w", encoding="utf-8").write(json.dumps(manifest))

# 认不出的架构后缀：这一份是**第三份** profile，专门给第 3 条用例用。
bad = dict(profile)
bad["id"] = "1.20.1-odd"
bad["libraries"] = libraries + [
    artifact("org.example:odd:1.0:natives-linux-foo", "org/example/odd/1.0/odd-1.0-natives-linux-foo.jar",
             b"odd-native"),
]
# 那份 profile 的 client 也要落在它自己的版本目录下（脚本按 <versions>/<id>/<id>.jar 找），
# 否则第 3 条用例会先撞上一次真实的下载请求，变成「网络失败」而不是「架构后缀认不出」。
write(os.path.join(meta, "versions", "1.20.1-odd", "1.20.1-odd.jar"), b"client-jar")
bad_json = os.path.join(meta, "versions", "1.20.1-odd", "1.20.1-odd.json")
os.makedirs(os.path.dirname(bad_json), exist_ok=True)
io.open(bad_json, "w", encoding="utf-8").write(json.dumps(bad))
io.open(os.path.join(meta, "versions", "manifest_v2.json"), "w", encoding="utf-8").write(json.dumps(
    {"versions": [{"id": "1.20.1-test", "url": "https://example.invalid/v.json", "sha1": sha1_of(version_json)},
                  {"id": "1.20.1-odd", "url": "https://example.invalid/v2.json", "sha1": sha1_of(bad_json)}]}))
PY

# --meta 必须给**目标平台的形态**：脚本里是 python（Windows 上是原生进程），它不认 MSYS 的 /c/... 形态。
# Linux 上 cygpath 是恒等垫片，于是同一行两个平台都对。
META_ARG=$(cygpath -w "$WORK/meta" 2>/dev/null || printf '%s' "$WORK/meta")

run() {   # run <label> <platform> <version> → 设置 OUT/RC
    OUT=$(UNIMUTE_FETCH_PLATFORM="$2" bash "$SCRIPT" --meta "$META_ARG" --version "$3" 2>&1)
    RC=$?
}

# 1) Linux：只解 natives-linux，不解 windows，也不解 arm64。
run linux linux/x86_64 1.20.1-test
NATIVES="$WORK/meta/natives/1.20.1-test"
if [ "$RC" -eq 0 ] \
   && printf '%s' "$OUT" | grep -q 'FETCH_HOST .*source=override os_name=linux natives=natives-linux arch=x86_64' \
   && [ -f "$NATIVES/liblwjgl.so" ] \
   && [ ! -f "$NATIVES/lwjgl.dll" ] && [ ! -f "$NATIVES/liblwjgl-arm64.so" ]; then
    pass "linux/x86_64 解出 liblwjgl.so，且没有 windows / arm64 的 natives"
else
    fail "linux/x86_64 选择不对（rc=$RC，目录内容：$(ls "$NATIVES" 2>/dev/null | tr '\n' ' ')）"
fi
printf '%s' "$OUT" | grep -q 'FETCH_NATIVES .*files=1' \
    && pass "linux/x86_64 only one natives archive extracted" \
    || fail "linux/x86_64 natives 解包条数不是 1：$(printf '%s' "$OUT" | grep FETCH_NATIVES)"

# 2) Windows：只解 natives-windows。先清掉上一轮解出来的文件——这条判的是「这一轮选了谁」。
rm -rf "$WORK/meta/natives"
run windows windows/x86_64 1.20.1-test
NATIVES="$WORK/meta/natives/1.20.1-test"
if [ "$RC" -eq 0 ] && [ -f "$NATIVES/lwjgl.dll" ] && [ ! -f "$NATIVES/liblwjgl.so" ]; then
    pass "windows/x86_64 解出 lwjgl.dll，且没有 linux 的 natives"
else
    fail "windows/x86_64 选择不对（rc=$RC，目录内容：$(ls "$NATIVES" 2>/dev/null | tr '\n' ' ')）"
fi

# 3) 认不出的架构后缀必须带码拒，不许静默跳过。
run odd linux/x86_64 1.20.1-odd
if [ "$RC" -eq 3 ] && printf '%s' "$OUT" | grep -q 'FETCH_FAILED kind=natives'; then
    pass "认不出的 natives 架构后缀带码拒绝（kind=natives）"
else
    fail "认不出的架构后缀没有被拒（rc=$RC）：$(printf '%s' "$OUT" | tail -3)"
fi

# 4) 平台覆盖值写错也必须带码拒，而不是退回主机默认值。
run bad-platform 'linux/sparc' 1.20.1-test
if [ "$RC" -eq 3 ] && printf '%s' "$OUT" | grep -q 'FETCH_FAILED kind=platform'; then
    pass "非法的 UNIMUTE_FETCH_PLATFORM 带码拒绝（kind=platform）"
else
    fail "非法平台值没有被拒（rc=$RC）：$(printf '%s' "$OUT" | tail -3)"
fi

echo
if [ "$FAILED" -gt 0 ]; then
    echo "FETCH_VANILLA FAIL  $FAILED 条用例失败（通过 $PASSED 条）"
    exit 1
fi
echo "FETCH_VANILLA PASS  $PASSED 条用例全部符合预期"
