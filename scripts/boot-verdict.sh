#!/usr/bin/env bash
# 引导链判决：只读日志，不出窗口。四条第（外加品牌泄漏与注入证据）各自给结论，最后一行是总判决。
#
# 判据（主导者 2026-11-29 定）：
#   1. atlas：日志出现 `Created: <w>x<h>x4 minecraft:textures/atlas/<name>.png-atlas`
#   2. tick ：`Preparing spawn area: N%` 单调递增，末值 ≥ 97
#   3. 收窗：`UNIMUTE_PROGRESS splash_closed reason=…` 出现，且原因是四路之一
#   4. 崩没崩：`Exception in thread "main"` 必须 0 条
# 附加（不影响总判决，但会打出来）：品牌泄漏 0、注入 applied 条数、按钮节点是否点到名。
set -uo pipefail

LOG=${1:?用法: boot-verdict.sh <日志路径>}
[ -f "$LOG" ] || { echo "没有这个日志: $LOG" >&2; exit 2; }

fail=0

# atlas 分「资源重载轮次」数：1.20.1 每轮建 12 张，两轮（首次加载 + 建窗后）合计 24。
# 文档口径写的「一轮 13 条」与我们实测的 12 有出入，所以按「同一轮内 ≥12」判，总量单独打出来。
atlas_total=$(grep -a -c "minecraft:textures/atlas/.*-atlas" "$LOG")
atlas_cycle_max=$(awk '
    /Reloading ResourceManager/ { if (n > max) max = n; n = 0 }
    /minecraft:textures\/atlas\/.*-atlas/ { n++ }
    END { if (n > max) max = n; print max + 0 }' "$LOG")
if [ "$atlas_cycle_max" -ge 12 ]; then
    printf 'ATLAS     PASS  单轮最多 %s 条 atlas（要求 ≥12），全日志合计 %s 条
'         "$atlas_cycle_max" "$atlas_total"
else
    printf 'ATLAS     FAIL  单轮最多 %s 条 atlas（要求 ≥12），全日志合计 %s 条
'         "$atlas_cycle_max" "$atlas_total"
    fail=1
fi

spawn=$(grep -a -o "Preparing spawn area: [0-9]\+%" "$LOG" | grep -a -o "[0-9]\+" | tr '
' ' ')
# 既有世界不需要生成出生区，`Preparing spawn area` 只在新建世界时才有。
# 所以"进没进世界"有两条证据路：刚生成完的出生区进度，或既有世界里的进档痕迹。
world_enter=$(grep -a -c -E "Loaded [0-9]+ advancements|logged in with entity id|Saving worlds" "$LOG")
if [ -n "${spawn// /}" ]; then
    mono=$(echo "$spawn" | awk '{ok=1; prev=$1+0; for(i=2;i<=NF;i++){ if($i+0<prev) ok=0; prev=$i+0 } print ok}')
    last=$(echo "$spawn" | awk '{print $NF}')
    if [ "$mono" = "1" ] && [ "${last:-0}" -ge 97 ]; then
        printf 'TICK      PASS  Preparing spawn area 单调递增，末值 %s%%（新世界生成，序列: %s）
' "$last" "$spawn"
    else
        printf 'TICK      FAIL  Preparing spawn area 非单调或末值不足（序列: %s）
' "$spawn"
        fail=1
    fi
elif [ "$world_enter" -gt 0 ]; then
    printf 'TICK      PASS  既有世界进档证据 %s 条（世界已生成，不需要出生区进度）
' "$world_enter"
else
    printf 'TICK      FAIL  既没有出生区进度，也没有进档痕迹（没进世界）
'
    fail=1
fi

closed=$(grep -a "UNIMUTE_PROGRESS splash_closed" "$LOG" | tail -1)
reason=$(printf '%s\n' "$closed" | grep -a -o 'reason=[a-zA-Z-]*' | head -1 | cut -d= -f2)
case "$reason" in
    main-loop|client-window|user|timeout) printf 'SPLASH    PASS  %s\n' "$closed" ;;
    "") printf 'SPLASH    FAIL  没有 splash_closed 记录\n'; fail=1 ;;
    *) printf 'SPLASH    FAIL  收窗原因不在四路之内: %s\n' "$closed"; fail=1 ;;
esac

exceptions=$(grep -a -c 'Exception in thread "main"' "$LOG")
if [ "$exceptions" -eq 0 ]; then
    printf 'CRASH     PASS  Exception in thread "main" 0 条\n'
else
    printf 'CRASH     FAIL  Exception in thread "main" %s 条\n' "$exceptions"
    fail=1
fi

# 崩在渲染/服务端线程时**没有** main 异常，原版只留下自己的崩溃报告；不认这一条就会把
# 「游戏里崩了」判成 PASS（实测：第五次真启动 12 条 atlas 齐、世界进得去，随后 AbstractMethodError）。
game_crash=$(grep -a -c -E '#@!@# Game crashed!|crash-reports/crash-[0-9]{4}-[0-9]{2}-' "$LOG")
if [ "$game_crash" -eq 0 ]; then
    printf 'GAMECRASH PASS  没有原版崩溃报告（Game crashed / crash-reports/crash-…）\n'
else
    printf 'GAMECRASH FAIL  出现原版崩溃报告 %s 处（崩在渲染/服务端线程，没有 main 异常）: %s\n' \
        "$game_crash" "$(grep -a -o -m1 -E 'crash-reports[/\\]crash-[0-9]{4}-[0-9]{2}-[0-9]{2}_[0-9.]+-client\.txt' "$LOG")"
    fail=1
fi

brand=$(grep -a -c -E "cpw\.mods|net\.fabricmc\.loader|fmlloader|KnotClient|earlydisplay" "$LOG")
printf 'BRAND     %s  第三方加载器字样 %s 条（必须 0）\n' "$([ "$brand" -eq 0 ] && echo PASS || echo FAIL)" "$brand"
[ "$brand" -eq 0 ] || fail=1

applied=$(grep -a -c "injection applied" "$LOG")
button=$(grep -a -c "class_442#method_25426" "$LOG")
printf 'INJECT    INFO  injection applied %s 条；class_442#method_25426 %s 条\n' "$applied" "$button"

# 「一条判决行都没有」不是失败，是没跑起来：它必须自成一栏（主导者 2026-11-29 定），
# 否则「全被拒」与「全没跑起来」在报表上是同一个数——真实教训是 classpath 写成相对路径那一次。
ran_lines=$(grep -a -c -E 'UNIMUTE_|minecraft:textures/atlas/' "$LOG")
if [ "$ran_lines" -eq 0 ]; then
    echo "BOOT_VERDICT_LINE verdict=DID_NOT_RUN exit=3 atlas=0 spawn=0 crashes=$exceptions brand=$brand applied=$applied log=$LOG"
    printf 'BOOT_VERDICT DID_NOT_RUN  %s\n' "$LOG"
    printf '  （日志里没有任何 UNIMUTE_ / atlas 行：没跑起来，不是被拒绝；退出码 3 与 FAIL 的 1 分开）\n'
    exit 3
fi

if [ "$fail" -eq 0 ]; then
    echo "BOOT_VERDICT PASS  $LOG"
    echo "BOOT_VERDICT_LINE verdict=PASS exit=0 atlas_cycle_max=$atlas_cycle_max spawn_last=${last:-none} crashes=$exceptions brand=$brand applied=$applied log=$LOG"
else
    echo "BOOT_VERDICT FAIL  $LOG"
    echo "BOOT_VERDICT_LINE verdict=FAIL exit=1 atlas_cycle_max=$atlas_cycle_max spawn_last=${last:-none} crashes=$exceptions brand=$brand applied=$applied log=$LOG"
fi
exit "$fail"
