#!/usr/bin/env bash
# 抓「用户此刻看得见的那一屏游戏画面」，只取游戏窗口自己的像素。
#
# 为什么不用整屏抓图：整屏会把用户桌面上别的窗口一起拍进去（实测抓到的是浏览器），
# 那种图不该进任何交付物。PrintWindow(PW_RENDERFULLCONTENT) 只取指定窗口的合成内容，
# 拿到的像素全部来自游戏 framebuffer。
#
# 时机：只在日志出现主菜单标记之后抓，所以抓到的不是过渡动画那一帧，
# 而是主界面已经接手之后的那一帧（splash_closed 早已发生）。
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
. "$HERE/lib/platform.sh"
# 这一条是**真·平台能力缺失**，不是我们偷懒：窗口像素要 PrintWindow(PW_RENDERFULLCONTENT)
# 从 Windows 桌面合成器里取，Linux 上对应的是 X11/Wayland 的另一套 API，我们没实现。
# 但「没实现」不许表现为 `powershell: command not found` —— 那会把「这个平台没有这个能力」
# 读成「脚本坏了」。所以这里显式停，并说清替代路径（Linux 判据走文字日志，见 sandbox-evidence.sh）。
if [ "$(unimute_platform)" != "windows" ]; then
    echo "CAPTURE_UNSUPPORTED platform=$(unimute_platform)：窗口像素抓取只实现了 Windows（PrintWindow）。" >&2
    echo "  Linux 一侧的判据不用截图：文字日志的 E1–E4a 见 scripts/sandbox-evidence.sh --machine cloud。" >&2
    exit 2
fi

OUT=${1:?用法: capture-window.sh <输出.png> [等到的主菜单标记]}
MARKER=${2:-"Realms Notification Availability checker"}
LOG=${LOG:-$HOME/.capy/work/mc-sandbox/out/pcl2-launch.log}
WAIT_SECONDS=${WAIT_SECONDS:-110}

powershell -NoProfile -Command "Get-CimInstance Win32_Process -Filter \"name='java.exe'\" | Where-Object { \$_.CommandLine -like '*mc-sandbox*' } | ForEach-Object { Stop-Process -Id \$_.ProcessId -Force }" >/dev/null 2>&1
rm -f "$LOG"
mkdir -p "$(dirname "$OUT")"

cd "$(dirname "$0")/.." || exit 1
TIMEOUT="$WAIT_SECONDS" bash scripts/pcl2-launch.sh > /tmp/pcl2-capture.out 2>&1 &

reached=0
for _ in $(seq 1 "$WAIT_SECONDS"); do
    if grep -aq "$MARKER" "$LOG" 2>/dev/null; then reached=1; break; fi
    sleep 1
done

status=1
if [ "$reached" -eq 0 ]; then
    echo "没等到主菜单标记（$MARKER），日志: $LOG" >&2
    tail -5 /tmp/pcl2-capture.out >&2
else
    # 抓帧规矩（主导者 2026-11-29 定）：轮询重试最多 6 次，抓完校验 sd>0 且 uniqueColors>50；
    # 校验不过不落文件，也不在报告里说有图。
    LOCAL=${LOCAL_SHOT:-$HOME/.capy/work/mc-sandbox/out/title-screen.png}
    mkdir -p "$(dirname "$LOCAL")"
    grabbed=0
    for attempt in 1 2 3 4 5 6; do
        rm -f "$LOCAL"
        GV_OUT="$(cygpath -w "$LOCAL")" powershell -NoProfile -ExecutionPolicy Bypass \
            -File "$(cygpath -w "$(dirname "$0")/grab-window.ps1")" > /tmp/grab-attempt.txt 2>&1
        line=$(grep -a "window=" /tmp/grab-attempt.txt | tail -1)
        echo "attempt $attempt: $line"
        colors=$(echo "$line" | sed -n 's/.*uniqueColors=\([0-9]*\).*/\1/p')
        if [ -n "${colors:-}" ] && [ "$colors" -gt 50 ] && [ -f "$LOCAL" ]; then
            grabbed=1
            break
        fi
        rm -f "$LOCAL"
        sleep 0.5
    done
    if [ "$grabbed" -eq 1 ] && [ -f "$LOCAL" ]; then
        mkdir -p "$(dirname "$OUT")"
        cp "$LOCAL" "$OUT" && echo "截图已落: $OUT"
        status=0
    else
        echo "抓帧 6 次都没拿到有效内容——本次没有截图，不落空文件" >&2
        status=6
    fi
    grep -a "splash_closed" "$LOG" | tail -1

    echo "injection: $(grep -a -c 'injection applied' "$LOG")  applied, class_442#method_25426: $(grep -a -c 'class_442#method_25426' "$LOG"), Exception in thread main: $(grep -a -c 'Exception in thread "main"' "$LOG")"
fi

powershell -NoProfile -Command "Get-CimInstance Win32_Process -Filter \"name='java.exe'\" | Where-Object { \$_.CommandLine -like '*mc-sandbox*' } | ForEach-Object { Stop-Process -Id \$_.ProcessId -Force }" >/dev/null 2>&1
[ -f "$OUT" ] && ls -l "$OUT"
exit "$status"
