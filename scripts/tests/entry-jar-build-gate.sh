#!/usr/bin/env bash
# 构建成功闸的判据（全程只碰临时目录，不构建、不打包、不启动游戏）。
#
# 事故背景见 scripts/build-gate.sh 的头注释：gradle 失败之后 entry-jar.sh 照样重打了 dist/ 里的 jar，
# 于是发行件里封着半编译字节，而它看起来一切正常。这里的四条用例把闸门钉住：
#   1. 没有标记 → 拒绝（[BUILD_NOT_VERIFIED]）；
#   2. 标记比最新 .class 旧 → 拒绝（[BUILD_STALE]），并把两个时间戳原样打出来；
#   3. 标记比 .class 新 → 通过，并打出 ENTRY_JAR_BUILD verdict=ok 与两个时间戳；
#   4. 标记里没有 finished= → 拒绝（[BUILD_MARKER_INVALID]），不许当成通过。
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
GATE="$REPO/scripts/build-gate.sh"
FAILED=0
WORK=$(mktemp -d)

pass() { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; FAILED=$((FAILED + 1)); }

cleanup() { rm -rf "$WORK"; }
trap cleanup EXIT

# 造一个假仓库：build/classes/java/main/dev/unimute/Fake.class 存在即可。
make_repo() {
    local root=$1 class_time=$2
    rm -rf "$root"
    mkdir -p "$root/build/classes/java/main/dev/unimute"
    printf 'x' > "$root/build/classes/java/main/dev/unimute/Fake.class"
    touch -d "@$class_time" "$root/build/classes/java/main/dev/unimute/Fake.class"
}

FAR_PAST=$(( $(date +%s) - 3600 ))
FAR_FUTURE=$(( $(date +%s) + 3600 ))

# 1) 没有标记 → 拒
R1="$WORK/no-marker"
make_repo "$R1" "$(( $(date +%s) - 60 ))"
OUT=$(bash "$GATE" "$R1" 2>&1); CODE=$?
if [ "$CODE" -eq 0 ]; then
    fail "no-marker：没有标记却通过了（闸门没生效）"
elif ! printf '%s' "$OUT" | grep -q 'BUILD_NOT_VERIFIED'; then
    fail "no-marker：没有带码拒绝（BUILD_NOT_VERIFIED）—— $(printf '%s' "$OUT" | head -1)"
elif ! printf '%s' "$OUT" | grep -q '不可信'; then
    fail "no-marker：拒绝行没说清为什么（dist/ 里的东西不可信）"
else
    pass "no-marker：退出码 $CODE，带码 BUILD_NOT_VERIFIED 并说明理由"
fi

# 2) 标记比 .class 旧 → 拒（正是事故形态：标记来自上一次成功构建，classes 之后又被改过）
R2="$WORK/stale"
make_repo "$R2" "$(( $(date +%s) - 10 ))"
printf 'finished=%s\ntasks=jar\n' "$FAR_PAST" > "$R2/build/.unimute-build-ok"
OUT=$(bash "$GATE" "$R2" 2>&1); CODE=$?
if [ "$CODE" -eq 0 ]; then
    fail "stale：标记比 .class 旧却通过了 —— 半编译字节会被封进发行件"
elif ! printf '%s' "$OUT" | grep -q 'BUILD_STALE'; then
    fail "stale：没有带码拒绝（BUILD_STALE）—— $(printf '%s' "$OUT" | head -1)"
elif ! printf '%s' "$OUT" | grep -q "finished=$FAR_PAST"; then
    fail "stale：没把标记的时间戳打出来（读的人要能直接对时间）"
else
    pass "stale：退出码 $CODE，带码 BUILD_STALE，两个时间戳原样打出"
fi

# 3) 标记比 .class 新 → 通过，并自证两个时间戳
R3="$WORK/fresh"
make_repo "$R3" "$FAR_PAST"
printf 'finished=%s\ntasks=jar\n' "$FAR_FUTURE" > "$R3/build/.unimute-build-ok"
OUT=$(bash "$GATE" "$R3" 2>&1); CODE=$?
if [ "$CODE" -ne 0 ]; then
    fail "fresh：正常标记被拒了 —— $(printf '%s' "$OUT" | head -1)"
elif ! printf '%s' "$OUT" | grep -q "ENTRY_JAR_BUILD verdict=ok .*finished=$FAR_FUTURE .*classes_newest="; then
    fail "fresh：通过时没有自证行（verdict=ok 与两个时间戳）—— $(printf '%s' "$OUT" | head -1)"
else
    pass "fresh：退出码 0，并打出 verdict=ok 与两个时间戳"
fi

# 4) 标记形态坏了 → 拒（不许「读不出就当通过」）
R4="$WORK/malformed"
make_repo "$R4" "$FAR_PAST"
printf 'tasks=jar\n' > "$R4/build/.unimute-build-ok"
OUT=$(bash "$GATE" "$R4" 2>&1); CODE=$?
if [ "$CODE" -eq 0 ]; then
    fail "malformed：标记里没有 finished= 却通过了"
elif ! printf '%s' "$OUT" | grep -q 'BUILD_MARKER_INVALID'; then
    fail "malformed：没有带码拒绝（BUILD_MARKER_INVALID）—— $(printf '%s' "$OUT" | head -1)"
else
    pass "malformed：退出码 $CODE，带码 BUILD_MARKER_INVALID"
fi

# 5) 正向自证：标记真能写出来，且写出来的标记能被闸门认（两侧接口对齐）
R5="$WORK/written"
make_repo "$R5" "$FAR_PAST"
mkdir -p "$R5/scripts"
cp "$REPO/scripts/build-mark-ok.sh" "$R5/scripts/"
bash "$R5/scripts/build-mark-ok.sh" jar > /dev/null 2>&1
if [ ! -f "$R5/build/.unimute-build-ok" ]; then
    fail "marker-writer：build-mark-ok.sh 没写出标记"
elif ! OUT=$(bash "$GATE" "$R5" 2>&1); then
    fail "marker-writer：自己写出的标记被闸门拒了 —— $(printf '%s' "$OUT" | head -1)"
else
    pass "marker-writer：build-mark-ok.sh 写的标记能被闸门认（两侧接口对齐）"
fi

if [ "$FAILED" -ne 0 ]; then
    echo "BUILD_GATE FAIL  $FAILED 条用例失败"
    exit 1
fi
echo "BUILD_GATE PASS  5 条用例（缺标记 / 标记过期 / 标记读不出 / 正常通过 / 写读两侧对齐）全部符合预期"
