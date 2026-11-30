#!/usr/bin/env bash
# 入口 jar 必须显式指明来源的判据（全程 --no-run，不启动游戏）。
#
# 为什么这条存在：脚本原来在没给 --entry-jar 时**自己从 build/classes + tools 现打一只薄 jar**，
# 而出厂那只（dist/unimute-boot-*.jar）带 12 个 bundled 真库。产品走 A、验收走 B，两边都在、都绿，
# 但验的不是要发的东西——ponder/flywheel 报「缺少类型 com.electronwill.nightconfig.core.UnmodifiableConfig」
# 就是这么来的：那个类在出厂那只里，在现打这只里一个都没有。
#
# 判据四条：
#   1. 不给入口 jar → 退出码 2 + 带码 ENTRY_JAR_UNSPECIFIED，且说明「自打那只不代表发布物」；
#   2. --entry-jar 与 --self-build-entry-jar 同时给 → 退出码 2 + ENTRY_JAR_CONFLICT，不替调用方选；
#   3. --entry-jar <jar> → source=external，且打出的 sha256 就是那只 jar 的 sha256；
#   4. --self-build-entry-jar → source=self-built，并且**同时**打出 ENTRY_JAR_WARN（说明结论不代表发布物）。
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
RUN="$REPO/scripts/sandbox-run.sh"
FAILED=0

pass() { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; FAILED=$((FAILED + 1)); }

if [ ! -d "$REPO/build/classes/java/main" ]; then
    echo "SKIP  还没有 build/classes/java/main（--no-run 也要它来打工具 classpath）"
    exit 0
fi

# 1) 什么都不给 → 拒
OUT=$(bash "$RUN" --no-run 2>&1); CODE=$?
if [ "$CODE" -ne 2 ]; then
    fail "default：退出码 $CODE（应为 2）—— 脚本仍在替调用方猜入口 jar"
elif ! printf '%s' "$OUT" | grep -q 'ENTRY_JAR_UNSPECIFIED'; then
    fail "default：没有带码拒（ENTRY_JAR_UNSPECIFIED）—— $(printf '%s' "$OUT" | tail -1)"
elif ! printf '%s' "$OUT" | grep -q '不代表发布物'; then
    fail "default：拒绝行没说清为什么（自打那只的装配路径与发布物不同）"
elif printf '%s' "$OUT" | grep -q '^ENTRY_JAR source='; then
    fail "default：被拒了却仍打了 ENTRY_JAR 行"
else
    pass "default：退出码 2，带码 ENTRY_JAR_UNSPECIFIED，并说明自打那只不代表发布物"
fi

# 2) 两个来源同时给 → 拒
TMPENTRY=$(mktemp -d)/entry.jar
printf 'not a real jar' > "$TMPENTRY"
OUT=$(bash "$RUN" --no-run --entry-jar "$TMPENTRY" --self-build-entry-jar 2>&1); CODE=$?
if [ "$CODE" -ne 2 ]; then
    fail "conflict：退出码 $CODE（应为 2）"
elif ! printf '%s' "$OUT" | grep -q 'ENTRY_JAR_CONFLICT'; then
    fail "conflict：没有带码拒（ENTRY_JAR_CONFLICT）—— $(printf '%s' "$OUT" | tail -1)"
else
    pass "conflict：退出码 2，带码 ENTRY_JAR_CONFLICT"
fi
rm -rf "$(dirname "$TMPENTRY")"

# 3) 给了 --entry-jar → source=external，sha 与那只 jar 一致
EXTERNAL_JAR="${UNIMUTE_TEST_ENTRY_JAR:-}"
if [ -z "$EXTERNAL_JAR" ]; then
    EXTERNAL_JAR=$(ls -1 "$REPO"/dist/unimute-boot-*.jar 2>/dev/null | head -1)
fi
if [ -z "$EXTERNAL_JAR" ] || [ ! -f "$EXTERNAL_JAR" ]; then
    echo "SKIP  没有可用的出厂入口 jar（$REPO/dist/unimute-boot-*.jar），第 3 条跳过"
else
    OUT=$(bash "$RUN" --no-run --entry-jar "$EXTERNAL_JAR" 2>&1); CODE=$?
    WANT_SHA=$(sha256sum "$EXTERNAL_JAR" | cut -d' ' -f1)
    WANT_BYTES=$(stat -c %s "$EXTERNAL_JAR")
    if [ "$CODE" -ne 0 ]; then
        fail "external：退出码 $CODE —— $(printf '%s' "$OUT" | tail -1)"
    elif ! printf '%s' "$OUT" | grep -q '^ENTRY_JAR source=external '; then
        fail "external：没有打出 source=external —— $(printf '%s' "$OUT" | grep '^ENTRY_JAR' | head -1)"
    elif ! printf '%s' "$OUT" | grep -q "sha256=$WANT_SHA"; then
        fail "external：打出的 sha256 不是那只 jar 的（应为 $WANT_SHA）"
    elif ! printf '%s' "$OUT" | grep -q "bytes=$WANT_BYTES"; then
        fail "external：打出的 bytes 不是那只 jar 的（应为 $WANT_BYTES）"
    elif printf '%s' "$OUT" | grep -q 'ENTRY_JAR_WARN'; then
        fail "external：给了发布物却仍警告「自打那只」"
    else
        pass "external：source=external，bytes 与 sha256 都与那只 jar 一致"
    fi
fi

# 4) 明确要求自打 → source=self-built，并且必须带警告
OUT=$(bash "$RUN" --no-run --self-build-entry-jar 2>&1); CODE=$?
if [ "$CODE" -ne 0 ]; then
    fail "self-build：退出码 $CODE —— $(printf '%s' "$OUT" | tail -1)"
elif ! printf '%s' "$OUT" | grep -q '^ENTRY_JAR source=self-built '; then
    fail "self-build：没有打出 source=self-built —— $(printf '%s' "$OUT" | grep '^ENTRY_JAR' | head -1)"
elif ! printf '%s' "$OUT" | grep -q 'sha256=.\{64\}'; then
    fail "self-build：自打那只没有 sha256 自证（报告要能说出验的是哪一只）"
elif ! printf '%s' "$OUT" | grep -q 'ENTRY_JAR_WARN'; then
    fail "self-build：没警告「结论不代表发布物」"
else
    pass "self-build：source=self-built + sha256 + 「不代表发布物」的警告"
fi

if [ "$FAILED" -ne 0 ]; then
    echo "ENTRY_JAR_REQUIRED FAIL  $FAILED 条用例失败"
    exit 1
fi
echo "ENTRY_JAR_REQUIRED PASS  4 条用例（缺省拒 / 冲突拒 / 外部 sha / 自打声明）全部符合预期"
