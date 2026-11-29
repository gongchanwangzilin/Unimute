#!/usr/bin/env bash
# 启动前失败页（XKX-18）的可重跑验收：两个失败形态各跑一次，逐项核对。
#
# 为什么不用真启动：这条要验的是「窗口还没建起来就失败」的那一刻。真启动要等游戏起来才失败，
# 而失败页专门服务的是「游戏根本没起来」的那些终局——拿真实制品反而验不到它。
#
# 每个场景检查四件事，缺一不可：
#   1. 退出码是 1（与改动前一致，界面不参与判定）；
#   2. stdout 有 UNIMUTE_LAUNCH_REFUSED 判决行（机器读的那条）；
#   3. 崩溃记录与装载报告先落盘（有码、有明细、有完整栈）；
#   4. stdout 有 UNIMUTE_FAILURE 一行，说明页面这一步真的走到了（窗口有没有画出来看截图，
#      这里断言的是「进程活到了开窗那一步」）。
#
# 用法：bash scripts/failure-page-check.sh [沙箱根目录]
#   JAR  入口 jar，默认取沙箱里 PCL2 那份
#   GAME 原版客户端 jar，默认取 meta 里的 1.20.1
set -uo pipefail

SANDBOX=${1:-$HOME/.capy/work/mc-sandbox}
JAR=${JAR:-$SANDBOX/pcl2/libraries/dev/unimute/unimute-boot/0.1.0/unimute-boot-0.1.0.jar}
GAME=${GAME:-D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.jar}
JAVA=${JAVA:-D:/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d/bin/java}
HOLD=${HOLD:-1500}
FAILED=0

# Java 是 Windows 程序，只认 Windows 路径：`/c/Users/...` 这种形态在 -cp 上会让它一条都找不到，
# 于是所有场景都退出 1 且零判决行——那个分布和「全部被拒绝」一模一样（本项目踩过一次）。
win() { case "$1" in /*) cygpath -w "$1" ;; *) printf '%s' "$1" ;; esac; }

say() { echo "== $*"; }
fail() { echo "FAIL $*"; FAILED=$((FAILED + 1)); }

run_case() {
    local name=$1 cp=$2 property=$3 code=$4
    local run="$SANDBOX/run-$name" log="$SANDBOX/out/fail-$name.log"
    rm -rf "$run"
    mkdir -p "$run" "$(dirname "$log")"
    # shellcheck disable=SC2086
    "$JAVA" -cp "$cp" $property -Dunimute.bootstrap.main=net.minecraft.client.main.Main \
        -Dunimute.failure.hold="$HOLD" dev.unimute.boot.UnimuteEntry \
        --gameDir "$(cygpath -w "$run")" --version 1.20.1 > "$log" 2>&1
    local exit_code=$?

    if grep -aq "ClassNotFoundException" "$log"; then
        fail "$name: 入口类都没找到——按「没跑起来」记，不是「被拒绝」"
        echo "   exit=$exit_code 见 $log"
        return
    fi
    [ "$exit_code" = 1 ] || fail "$name: 退出码 $exit_code（应为 1）"
    grep -aq "UNIMUTE_LAUNCH_REFUSED code=$code" "$log" || fail "$name: 没有 $code 的判决行"
    grep -aq "UNIMUTE_FAILURE crash=" "$log" || fail "$name: 没有走到开窗那一步"

    local crash report
    crash=$(ls "$run"/crash-reports/unimute-boot-*.txt 2>/dev/null | head -1)
    report="$run/unimute-report.json"
    [ -n "${crash:-}" ] || fail "$name: 没有崩溃记录"
    if [ -n "${crash:-}" ]; then
        grep -q "^码: $code" "$crash" || fail "$name: 崩溃记录里的码不是 $code"
        grep -q "^堆栈:" "$crash" || fail "$name: 崩溃记录里没有堆栈段"
    fi
    [ -f "$report" ] || fail "$name: 没有装载报告"
    echo "   exit=$exit_code crash=${crash:-<none>} report=$report"
}

say "场景 1：-Dunimute.mappings 指向不存在的文件 → MAPPINGS_UNREADABLE"
run_case mappings "$(win "$JAR");$(win "$GAME")" \
    "-Dunimute.mappings=$(win "$SANDBOX")/does-not-exist.tiny" MAPPINGS_UNREADABLE

say "场景 2：-cp 上没有客户端 jar → HOST_JAR_UNRESOLVED"
run_case hostjar "$(win "$JAR")" "-Dunimute.keep=1" HOST_JAR_UNRESOLVED

if [ "$FAILED" -ne 0 ]; then
    echo "FAIL $FAILED 项不符合预期"
    exit 1
fi
echo "OK 启动前失败页两项场景全部通过（窗口截图见 scripts/capture-window.sh 那一路）"
