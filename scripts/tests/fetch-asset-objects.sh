#!/usr/bin/env bash
# fetch-asset-objects.sh 的离线用例：不碰网络，判「选谁、跳谁、什么时候拒」。
#
# 用例：
#   1) 默认排除 minecraft/sounds/：`ASSETS_INDEX … excluded=1 selected=1`，且不发起下载；
#   2) 已经存在且 sha1 对的对象跳过（downloaded=0 skipped=1）——「文件在了」要靠 sha1 才能当证据；
#   3) 版本 json 不存在 → FETCH_ASSETS_FAILED kind=version-json，退出 3（不许静默成功）；
#   4) 索引里 objects 为空 → FETCH_ASSETS_FAILED kind=assets-index，退出 3。
#
# 用法： bash scripts/tests/fetch-asset-objects.sh
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
SCRIPT="$REPO/scripts/fetch-asset-objects.sh"
PY=${PYTHON:-python}
command -v "$PY" >/dev/null 2>&1 || { PY=python3; }
command -v "$PY" >/dev/null 2>&1 || { echo "找不到 python" >&2; exit 2; }

# 混合形态（Windows 上 C:/…）：脚本是原生 python，不认 MSYS 的 /c/…；bash 认 C:/…。
BASE=$(cygpath -m "$REPO" 2>/dev/null || printf '%s' "$REPO")
WORK="$BASE/.tmp-assets-test-$$"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/meta/assets/indexes" "$WORK/meta/versions/1.20.1"

PASSED=0
FAILED=0
pass() { echo "PASS  $1"; PASSED=$((PASSED + 1)); }
fail() { echo "FAIL  $1"; FAILED=$((FAILED + 1)); }

"$PY" - "$WORK" <<'PY'
import hashlib, io, json, os, sys

work = sys.argv[1]
meta = os.path.join(work, "meta")
os.makedirs(os.path.join(meta, "assets", "indexes"), exist_ok=True)

content = b"lang-object"
digest = hashlib.sha1(content).hexdigest()
target = os.path.join(meta, "assets", "objects", digest[:2], digest)
os.makedirs(os.path.dirname(target), exist_ok=True)
with open(target, "wb") as handle:
    handle.write(content)

objects = {
    "minecraft/lang/en_us.json": {"hash": digest, "size": len(content)},
    "minecraft/sounds/note/x.ogg": {"hash": "0" * 40, "size": 10},
}
io.open(os.path.join(meta, "assets", "indexes", "5.json"), "w", encoding="utf-8").write(
    json.dumps({"objects": objects}))
io.open(os.path.join(meta, "versions", "1.20.1", "1.20.1.json"), "w", encoding="utf-8").write(
    json.dumps({"assetIndex": {"id": "5", "url": "https://example.invalid/5.json", "sha1": "x"}}))
io.open(os.path.join(meta, "assets", "indexes", "empty.json"), "w", encoding="utf-8").write(
    json.dumps({"objects": {}}))
PY

META_ARG=$(cygpath -w "$WORK/meta" 2>/dev/null || printf '%s' "$WORK/meta")

# 1) + 2) 默认档：排除音频、已有对象按 sha1 跳过。
OUT=$(bash "$SCRIPT" --meta "$META_ARG" --version 1.20.1 2>&1)
RC=$?
if [ "$RC" -eq 0 ] && printf '%s' "$OUT" | grep -q 'ASSETS_INDEX .*excluded=1 .*selected=1'; then
    pass "默认排除 minecraft/sounds/（excluded=1 selected=1）"
else
    fail "默认排除不对（rc=$RC）：$(printf '%s' "$OUT" | head -3 | tr '\n' ' ')"
fi
if printf '%s' "$OUT" | grep -q 'FETCH_ASSETS_OK .*downloaded=0 skipped=1'; then
    pass "已存在且 sha1 一致的对象跳过（downloaded=0 skipped=1）"
else
    fail "跳过判据不对：$(printf '%s' "$OUT" | grep FETCH_ASSETS_OK)"
fi

# 3) 版本 json 不存在：必须带码拒，而不是"什么都没下但退出 0"。
OUT=$(bash "$SCRIPT" --meta "$META_ARG" --version 9.9.9 2>&1)
RC=$?
if [ "$RC" -eq 3 ] && printf '%s' "$OUT" | grep -q 'FETCH_ASSETS_FAILED kind=version-json'; then
    pass "缺版本 json 带码拒绝（kind=version-json）"
else
    fail "缺版本 json 没有被拒（rc=$RC）：$(printf '%s' "$OUT" | tail -2)"
fi

# 4) 空索引：同样带码拒——"0 个对象"与"索引读不出来"必须是两个结论。
OUT=$(bash "$SCRIPT" --meta "$META_ARG" --index empty 2>&1)
RC=$?
if [ "$RC" -eq 3 ] && printf '%s' "$OUT" | grep -q 'FETCH_ASSETS_FAILED kind=assets-index'; then
    pass "空索引带码拒绝（kind=assets-index）"
else
    fail "空索引没有被拒（rc=$RC）：$(printf '%s' "$OUT" | tail -2)"
fi

echo
if [ "$FAILED" -gt 0 ]; then
    echo "FETCH_ASSETS FAIL  $FAILED 条用例失败（通过 $PASSED 条）"
    exit 1
fi
echo "FETCH_ASSETS PASS  $PASSED 条用例全部符合预期"
