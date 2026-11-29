#!/usr/bin/env bash
# 入口点探针的判据：装上它之后，日志里必须出现 `UNIMUTE_ENTRYPOINT_PROBE OK unimute-entry-probe`，
# 且 `entrypoints ran=1`。
#
# 为什么断言这两样、别的一概不管：这一栏（模组入口点执行，权重 10%）唯一要证明的事就是
# 「我们的入口点调用链真的把模组代码跑起来了」。断言更多东西，失败时分不清是这条电路断了还是别的坏了——
# 而分不清这两件事，正是这一栏从 0 到 1 的全部意义。
#
# 用法：
#   bash scripts/tests/entrypoint-probe.sh [日志文件]
#   不给日志时按顺序找：$UNIMUTE_PROBE_LOG、~/.capy/work/mc-sandbox/out/ 下最新的提到探针的日志。
#   找不到日志就 SKIP（启动 Minecraft 只能由主导者放行，这条用例不自己起游戏）。
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
TOKEN="UNIMUTE_ENTRYPOINT_PROBE OK unimute-entry-probe"
FAILED=0

pass() { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; FAILED=$((FAILED + 1)); }

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

# 1) 产物本身：能打出来、里面有描述符与入口类、token 就写在这个类里。
OUT=$(bash "$REPO/scripts/probe-mod.sh" --out "$WORK/mods" 2>&1)
STATUS=$?
if [ "$STATUS" -ne 0 ]; then
    fail "build：探针打不出来 —— $(printf '%s' "$OUT" | tail -2 | tr '\n' ' ')"
else
    JAR=$(printf '%s\n' "$OUT" | sed -n 's/^PROBE_MOD path=\([^ ]*\).*/\1/p' | head -1)
    if [ -z "$JAR" ] || [ ! -f "$JAR" ]; then
        fail "build：PROBE_MOD 行里没有可用路径 —— $(printf '%s' "$OUT" | head -2 | tr '\n' ' ')"
    elif ! unzip -Z1 "$JAR" | tr -d '\r' | grep -qx 'fabric.mod.json'; then
        fail "build：产物里没有 fabric.mod.json"
    elif ! unzip -Z1 "$JAR" | tr -d '\r' | grep -qx 'dev/unimute/probe/EntryProbe.class'; then
        fail "build：产物里没有入口类 dev/unimute/probe/EntryProbe.class"
    elif ! unzip -p "$JAR" dev/unimute/probe/EntryProbe.class | grep -qa 'UNIMUTE_ENTRYPOINT_PROBE OK'; then
        fail "build：入口类的常量池里没有那行 token（打印的不是它，验收会永远等不到）"
    else
        pass "build：$(basename "$JAR") 带描述符、入口类与 token"
    fi
    # 字节码版本必须与游戏一致（65 = Java 21）。实测吃过一次：探针编成 class 69，
    # 报 UnsupportedClassVersionError → MOD_CLASS_LINK_FAILED → 看起来像入口点链路断了，白跑一轮启动。
    CLASSFILE=$(printf '%s\n' "$OUT" | sed -n 's/.*classfile=\([0-9]*\).*/\1/p' | head -1)
    if [ "${CLASSFILE:-0}" -eq 65 ]; then
        pass "build：classfile=65（Java 21，与游戏一致）"
    else
        fail "build：classfile=${CLASSFILE:-<没有这一行>}，应为 65（Java 21）"
    fi
fi

# 2) 真跑出来的日志：token + entrypoints ran=1。
LOG=${1:-${UNIMUTE_PROBE_LOG:-}}
if [ -z "$LOG" ]; then
    for candidate in $(ls -t "$HOME/.capy/work/mc-sandbox/out"/*.log 2>/dev/null | head -8); do
        if grep -qa 'unimute-entry-probe' "$candidate" 2>/dev/null; then
            LOG=$candidate
            break
        fi
    done
fi

if [ -z "$LOG" ] || [ ! -f "$LOG" ]; then
    echo "SKIP  log：还没有提到 unimute-entry-probe 的启动日志（启动 Minecraft 由主导者放行）"
    echo "      装法：bash scripts/probe-mod.sh（默认落到 ~/.capy/work/mc-sandbox/probe-mods/），"
    echo "      然后由主导者的启动脚本按「一组模组」装进 run/mods"
else
    if grep -qa "$TOKEN" "$LOG"; then
        pass "log：出现了 $TOKEN（$LOG）"
    else
        fail "log：日志里没有那行 token —— 入口点没被执行（$LOG）"
    fi
    RAN=$(grep -aoE 'entrypoints ran=[0-9]+' "$LOG" | tail -1 | cut -d= -f2)
    if [ "${RAN:-0}" -eq 1 ]; then
        pass "log：entrypoints ran=1"
    else
        fail "log：entrypoints ran=${RAN:-<没有这一行>}（应为 1）"
    fi
fi

if [ "$FAILED" -gt 0 ]; then
    echo "ENTRYPOINT_PROBE FAIL  $FAILED 条判据不成立"
    exit 1
fi
echo "ENTRYPOINT_PROBE PASS  探针可打进沙箱；日志判据见上（未起游戏时记 SKIP，不算通过）"
