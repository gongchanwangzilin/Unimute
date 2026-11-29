#!/usr/bin/env bash
# 一次跑完的引导链验收：起一次游戏 → 抓主菜单那一帧 → 等进世界 → 关掉 → 出判决行。
#
# **默认不跑。** 起窗口会在用户屏幕上真的弹出一次，所以必须显式放行：
#
#     UNIMUTE_GO=1 bash scripts/boot-acceptance.sh [截图输出路径]
#
# 放行之前脚本自己还会拒绝三种情况：已经有一个沙箱游戏在跑（一次只跑一个）、
# 别名 json 审计不通过（省得起一次注定失败的游戏）、世界没准备好。
set -uo pipefail

SHOT=${1:-$HOME/.capy/drive/captain-mawspw/renders/UNIM-34/title-screen.png}
WORLD=${WORLD:-unimute-probe}
LOCAL_SHOT=${LOCAL_SHOT:-$HOME/.capy/work/mc-sandbox/out/title-screen.png}
SANDBOX=${SANDBOX:-$HOME/.capy/work/mc-sandbox}
LOG=${LOG:-$SANDBOX/out/acceptance.log}
GAMEDIR=${GAMEDIR:-$SANDBOX/run-pcl2}
WAIT_WORLD=${WAIT_WORLD:-150}
HERE=$(cd "$(dirname "$0")" && pwd)

if [ "${UNIMUTE_GO:-0}" != "1" ]; then
    cat <<'EOF'
没有放行。这一步会在用户屏幕上真的弹一次游戏窗口，所以必须显式给许可：

    UNIMUTE_GO=1 bash scripts/boot-acceptance.sh [截图输出路径]

它做的事（一次，不重试）：
  1) 别名 json 审计（不起进程）——不通过就停；
  2) 起一次 PCL2 别名 + --quickplay-singleplayer <world>；
  3) 主菜单标记出现后抓一帧到截图路径（只取游戏窗口像素）；
  4) 等 Preparing spawn area / atlas 证据，或超时；
  5) 关掉游戏，跑 boot-verdict.sh 出四行结论 + 总判决。
EOF
    exit 0
fi

running=$(powershell -NoProfile -Command "(Get-CimInstance Win32_Process -Filter \"name='java.exe'\" | Where-Object { \$_.CommandLine -like '*mc-sandbox*' }).Count" 2>/dev/null | tr -d '\r')
if [ "${running:-0}" -gt 0 ]; then
    echo "已经有一个沙箱游戏在跑（$running 个 java 进程）——一次只跑一个，先处理它。" >&2
    exit 3
fi

echo "== 1/5 别名 json 审计（不启动）"
bash "$HERE/alias-audit.sh" || { echo "别名审计不过，不起游戏。" >&2; exit 4; }

echo "== 2/5 准备世界与日志"
mkdir -p "$GAMEDIR/saves" "$(dirname "$SHOT")" "$(dirname "$LOG")"
if [ -d "$SANDBOX/run/saves/$WORLD" ] && [ ! -d "$GAMEDIR/saves/$WORLD" ]; then
    cp -r "$SANDBOX/run/saves/$WORLD" "$GAMEDIR/saves/$WORLD"
    echo "世界已就位: $GAMEDIR/saves/$WORLD"
fi
[ -d "$GAMEDIR/saves/$WORLD" ] || { echo "没有可用的世界 $WORLD，先跑 worldgen。" >&2; exit 5; }
rm -f "$LOG"

echo "== 3/5 起游戏（一次）"
EXTRA_GAME_ARGS="--quickPlaySingleplayer $WORLD" TIMEOUT="$WAIT_WORLD" LOG="$LOG" \
    bash "$HERE/pcl2-launch.sh" > /tmp/pcl2-acceptance.out 2>&1 &
launcher=$!

for _ in $(seq 1 "$WAIT_WORLD"); do
    grep -aq "Realms Notification Availability checker" "$LOG" 2>/dev/null && break
    kill -0 "$launcher" 2>/dev/null || break
    sleep 1
done

echo "== 4/5 抓主菜单那一帧（只取游戏窗口）"
# quickplay 会在几秒内把画面切进世界，所以主菜单那一帧要立刻抓，不能等。
sleep 1
GV_OUT="$(cygpath -w "$SHOT")" powershell -NoProfile -ExecutionPolicy Bypass \
    -File "$(cygpath -w "$HERE/grab-window.ps1")" 2>&1 | tail -2

for _ in $(seq 1 "$WAIT_WORLD"); do
    grep -aq "Preparing spawn area" "$LOG" 2>/dev/null && break
    kill -0 "$launcher" 2>/dev/null || break
    sleep 1
done
sleep 4
WORLD_SHOT=${WORLD_SHOT:-$HOME/.capy/work/mc-sandbox/out/world.png}
GV_OUT="$(cygpath -w "$WORLD_SHOT")" powershell -NoProfile -ExecutionPolicy Bypass     -File "$(cygpath -w "$HERE/grab-window.ps1")" 2>&1 | tail -1
[ -f "$WORLD_SHOT" ] && echo "世界内截帧: $WORLD_SHOT"

powershell -NoProfile -Command "Get-CimInstance Win32_Process -Filter \"name='java.exe'\" | Where-Object { \$_.CommandLine -like '*mc-sandbox*' } | ForEach-Object { Stop-Process -Id \$_.ProcessId -Force }" >/dev/null 2>&1
wait "$launcher" 2>/dev/null

echo "== 5/5 判决"
bash "$HERE/boot-verdict.sh" "$LOG"
verdict=$?

echo
echo "截图: $SHOT"
[ -f "$SHOT" ] && ls -l "$SHOT"
exit "$verdict"
