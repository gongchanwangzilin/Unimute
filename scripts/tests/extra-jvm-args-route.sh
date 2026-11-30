#!/usr/bin/env bash
# 额外 JVM 参数直通道（UNIMUTE_EXTRA_JVM_ARGS / --extra-jvm-arg）的接线判据。全程 --no-run，不启动游戏。
#
# 为什么要有这条通道：L5 的自证开关（`-Dunimute.ui.selftest=mods`：不靠鼠标、走玩家点击同一条路把 Mods 屏
# 打开一次）必须能经我们的启动入口传进去。手拼 BootMain 命令行等于绕开唯一入口，而且那条命令既不进 recipe
# 也不进日志，下一轮没人知道「这次到底带了哪些开关」。
#
# 判据六条：
#   1. 默认空 → 不追加任何东西、不打 EXTRA_JVM_ARGS 行（命令行一字不变）；
#   2. 环境变量两个参数 → 逐个进命令行，并打出 count 与 args；
#   3. --extra-jvm-arg 可重复；
#   4. 带引号 → 启动前拒（退出码 2），不许原样塞进去；
#   5. 连续/首尾空白（= 空项）→ 启动前拒——按空格拆会静默丢掉它，那正是「不许吞」的形态；
#   6. 不以 - 开头的 token → 启动前拒（java 会把它当成主类名）。
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
RUN="$REPO/scripts/sandbox-run.sh"
FAILED=0

pass() { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; FAILED=$((FAILED + 1)); }

if [ ! -d "$REPO/build/classes/java/main" ]; then
    echo "SKIP  还没有 build/classes/java/main（--no-run 也要它来打入口 jar）"
    exit 0
fi

# 1) 默认：不追加、不打行
OUT=$(bash "$RUN" --self-build-entry-jar --no-run 2>&1); CODE=$?
if [ "$CODE" -ne 0 ]; then
    fail "default：--no-run 退出码 $CODE（应为 0）"
elif printf '%s' "$OUT" | grep -q '^EXTRA_JVM_ARGS'; then
    fail "default：没设变量却打了 EXTRA_JVM_ARGS 行"
else
    pass "default：不追加任何参数，也不打多余的行"
fi

# 2) 环境变量两个参数
OUT=$(UNIMUTE_EXTRA_JVM_ARGS="-Dunimute.ui.selftest=mods -Dfoo=bar" bash "$RUN" --self-build-entry-jar --no-run 2>&1); CODE=$?
if [ "$CODE" -ne 0 ]; then
    fail "env：退出码 $CODE（应为 0）"
elif ! printf '%s' "$OUT" | grep -q '^EXTRA_JVM_ARGS count=2 args=-Dunimute.ui.selftest=mods -Dfoo=bar$'; then
    fail "env：没有打出 count=2 与两个参数 —— $(printf '%s' "$OUT" | grep '^EXTRA_JVM_ARGS' | head -1)"
elif ! printf '%s' "$OUT" | grep -q -- '--jvm-arg -Dunimute.ui.selftest=mods'; then
    fail "env：命令行里没有 --jvm-arg -Dunimute.ui.selftest=mods"
elif ! printf '%s' "$OUT" | grep -q -- '--jvm-arg -Dfoo=bar'; then
    fail "env：命令行里没有 --jvm-arg -Dfoo=bar"
else
    pass "env：两个参数逐个进命令行，并打出 count 与 args"
fi

# 3) --extra-jvm-arg 可重复
OUT=$(bash "$RUN" --self-build-entry-jar --no-run --extra-jvm-arg -Da=1 --extra-jvm-arg -Db=2 2>&1); CODE=$?
if [ "$CODE" -ne 0 ]; then
    fail "flag：退出码 $CODE（应为 0）"
elif ! printf '%s' "$OUT" | grep -q '^EXTRA_JVM_ARGS count=2 args=-Da=1 -Db=2$'; then
    fail "flag：重复两次没有累加成 count=2 —— $(printf '%s' "$OUT" | grep '^EXTRA_JVM_ARGS' | head -1)"
else
    pass "flag：--extra-jvm-arg 重复可选，累加成 count=2"
fi

# 4) 带引号 → 拒
OUT=$(UNIMUTE_EXTRA_JVM_ARGS='-Dfoo="bar baz"' bash "$RUN" --self-build-entry-jar --no-run 2>&1); CODE=$?
if [ "$CODE" -ne 2 ]; then
    fail "quotes：退出码 $CODE（应为 2）"
elif ! printf '%s' "$OUT" | grep -q 'EXTRA_JVM_ARGS_INVALID'; then
    fail "quotes：没有带码拒（EXTRA_JVM_ARGS_INVALID）"
else
    pass "quotes：退出码 2，带码 EXTRA_JVM_ARGS_INVALID"
fi

# 5) 空项 → 拒
OUT=$(UNIMUTE_EXTRA_JVM_ARGS='-Da=1  -Db=2' bash "$RUN" --self-build-entry-jar --no-run 2>&1); CODE=$?
if [ "$CODE" -ne 2 ]; then
    fail "gap：退出码 $CODE（应为 2）"
elif ! printf '%s' "$OUT" | grep -q '空项'; then
    fail "gap：报错没说是空项 —— $(printf '%s' "$OUT" | tail -1)"
else
    pass "gap：连续空白被识别成空项并拒"
fi

# 6) 不以 - 开头 → 拒
OUT=$(UNIMUTE_EXTRA_JVM_ARGS='-Da=1 oops' bash "$RUN" --self-build-entry-jar --no-run 2>&1); CODE=$?
if [ "$CODE" -ne 2 ]; then
    fail "bare：退出码 $CODE（应为 2）"
elif ! printf '%s' "$OUT" | grep -q 'oops'; then
    fail "bare：报错没点名那个 token —— $(printf '%s' "$OUT" | tail -1)"
else
    pass "bare：不以 - 开头的 token 被点名并拒"
fi

if [ "$FAILED" -gt 0 ]; then
    echo "EXTRA_JVM_ARGS_ROUTE FAIL  $FAILED 条判据不成立"
    exit 1
fi
echo "EXTRA_JVM_ARGS_ROUTE PASS  六条接线判据全部成立（全程 --no-run，未启动游戏）"
