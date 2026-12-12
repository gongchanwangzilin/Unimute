#!/usr/bin/env bash
# 一次启动的判决归因**唯一落点**：退出码 + stdout 判决行 + 未捕获崩溃，三项同看。
#
# 为什么必须在这里，而不是每个脚本各写一遍：
#
#   `EXIT_REFUSED`（拒绝）与 JVM 未捕获崩溃的默认退出码**都是 1**。只看退出码，脚本必然把
#   「我们/模组崩了」记成「按条款拒绝」——真实事故：真实 Forge 制品让加载器 EXIT=3，而外部脚本
#   把它读成「模组被拒绝」，结论完全相反。所以归因的第一判据是 **stdout 里的判决行**，
#   退出码只是佐证；一条判决行都没有的时候，结论是「没跑起来」，**不是「被拒绝」**。
#
# 判决行（stdout，逐条原样；取自 LoaderMain / BootMain / UnimuteEntry 的产出点）：
#
#   PASS                     计划/装载通过（`PASS <制品> mods=…` 是逐件形态，同样算判决行）
#   REFUSED                  拒绝（其下逐条 `refusal <类别>/<码> clause=… subject=… detail=…`）
#   refusal <类别>/<码> …    单条拒绝明细；它自己就够定性
#   UNIMUTE_LAUNCH_REFUSED code=<码>   引导链在进加载器之前按条款拒绝
#
# 退出码语义（加载器侧，LoaderMain / BootMain 共用）：
#
#   0  计划（放行，未执行）/ 正常结束
#   1  按条款拒绝
#   2  参数错（用法、路径、命名空间这类，不是判决）
#   3  加载器自身崩溃（未捕获异常、装配层自检失败）
#   4  脚本到点杀了子进程（超时，只证明它当时还活着）
#   5  子进程退出但没有任何判决行（「没判决」不是「被拒绝」）
#
# 用法：
#   . "$HERE/lib/verdict.sh"
#   fields=$(unimute_verdict "$LOG" "$CODE")     # verdict=… judgement=… refusal=… crash=… run_evidence=…
#   unimute_verdict_report "$LOG" "$CODE" "$RECIPE" "$STDERR_LOG"
set -uo pipefail

# —— 证据计数：正则只在这里出现，调用方不许再写一份（两份判据迟早会漂）。
# 出生区进度：原版在中文 locale 下打全角冒号（U+FF1A），只写半角会把 76 行单调递增的进度判成 0，
# 于是成功启动与「没跑起来」长得一模一样。
UNIMUTE_SPAWN_RE='Preparing spawn area: *[0-9]+%|准备生成区域中[：:]? *[0-9]+%'
UNIMUTE_ATLAS_RE='Created: [0-9]+x[0-9]+x[0-9]+ minecraft:textures/atlas/'
UNIMUTE_LAG_RE="Can't keep up|无法跟上|后运行了"
# 游戏自己崩的证据：原版崩在渲染/服务端线程时**没有** `Exception in thread "main"`，
# 只留下 `#@!@# Game crashed!` 与 `crash-reports/crash-<日期>-…-client.txt`；
# `CHILD_CRASH_REPORT` 是 BootMain 那一档（两份流里没有异常行、但游戏目录留下了原版崩溃报告）。
UNIMUTE_GAME_CRASH_RE='#@!@# Game crashed!|crash-reports/crash-[0-9]{4}-[0-9]{2}-|CHILD_CRASH_REPORT'
# 拒绝行：优先级高于 PASS——没有任何路径在「决定放行」之后还打一条拒绝行，反过来 `--strict`
# 会在逐件 PASS 之后打 `REFUSED strict: …`，那才是判决。
UNIMUTE_REFUSAL_RE='^UNIMUTE_LAUNCH_REFUSED code=|^REFUSED([[:space:]]|$)|^refusal '
UNIMUTE_PASS_RE='^PASS([[:space:]]|$)'

# 命中行数（0 也算数，返回非零退出码是 grep 的约定，不是错）。
unimute_count() {
    local log=$1 pattern=$2 n
    n=$(grep -a -c -E "$pattern" "$log" 2>/dev/null)
    echo "${n:-0}"
}

unimute_atlas_lines() { unimute_count "$1" "$UNIMUTE_ATLAS_RE"; }
unimute_spawn_lines() { unimute_count "$1" "$UNIMUTE_SPAWN_RE"; }
unimute_lag_lines() { unimute_count "$1" "$UNIMUTE_LAG_RE"; }
unimute_progress_steps() { unimute_count "$1" 'UNIMUTE_PROGRESS'; }
unimute_step_lines() { unimute_count "$1" 'UNIMUTE_PROGRESS step=[A-Z_]+'; }
unimute_tick_lines() { unimute_count "$1" 'TICKPROBE'; }
unimute_main_exceptions() { unimute_count "$1" 'Exception in thread "main"'; }
unimute_game_crash_lines() { unimute_count "$1" "$UNIMUTE_GAME_CRASH_RE"; }

# 「跑起来过」的正数自证：进度行、atlas、出生区，任一项非零就说明 JVM 真的进到过我们的引导链里。
unimute_run_evidence() {
    local log=$1
    echo $(( $(unimute_progress_steps "$log") + $(unimute_atlas_lines "$log") + $(unimute_spawn_lines "$log") ))
}

# 判决行归类：refused / pass / none。一条都没有就是 none —— 那一档的含义只有「没跑起来」。
unimute_judgement() {
    local log=$1
    if grep -a -q -E "$UNIMUTE_REFUSAL_RE" "$log" 2>/dev/null; then
        echo refused
    elif grep -a -q -E "$UNIMUTE_PASS_RE" "$log" 2>/dev/null; then
        echo pass
    else
        echo none
    fi
}

# 拒绝码：优先逐条 `refusal <类别>/<码>`，其次引导链的 `UNIMUTE_LAUNCH_REFUSED code=<码>`。
unimute_refusal_code() {
    local log=$1 code
    code=$(grep -a -o -m1 -E '^refusal [A-Za-z_]+/[A-Za-z0-9_]+' "$log" 2>/dev/null | sed -E 's/^refusal //')
    if [ -z "${code:-}" ]; then
        code=$(grep -a -o -m1 -E '^UNIMUTE_LAUNCH_REFUSED code=[A-Za-z0-9_]+' "$log" 2>/dev/null | sed -E 's/.*code=//')
    fi
    echo "${code:-none}"
}

# 崩溃来源：main（未捕获异常，两条流任一）/ game（原版崩溃报告）/ loader（BootMain 报的子 JVM 失败）/ none。
unimute_crash_source() {
    local log=$1
    if grep -a -q 'Exception in thread "main"' "$log" 2>/dev/null; then
        echo main
    elif grep -a -q -E "$UNIMUTE_GAME_CRASH_RE" "$log" 2>/dev/null; then
        echo game
    else
        echo none
    fi
}

# 一次启动的判决。输出一行 key=value，供调用方直接读，不再自己判。
unimute_verdict() {
    local log=$1 exit_code=$2 judgement crash refusal evidence verdict
    judgement=$(unimute_judgement "$log")
    crash=$(unimute_crash_source "$log")
    refusal=$(unimute_refusal_code "$log")
    evidence=$(unimute_run_evidence "$log")
    if [ "$judgement" = refused ]; then
        # 判决行说拒绝，退出码是几都不改这个结论。
        verdict=REFUSED
    elif [ "$crash" != none ]; then
        # 崩了，且没有拒绝判决行：这是「没跑起来（或跑到一半没了）」，不是「被拒绝」。
        verdict=CRASHED
    elif [ "$judgement" = pass ]; then
        case "$exit_code" in
            0) verdict=RAN ;;
            3) verdict=CRASHED; crash=loader ;;
            4) verdict=TIMED_OUT ;;
            5) verdict=NO_DECISION ;;
            *) verdict=UNKNOWN_STOP ;;
        esac
    elif [ "$exit_code" = 2 ]; then
        # 参数错是我们自己这一侧的判决（用法/路径），不是制品被拒。
        verdict=USAGE
    elif [ "$evidence" -gt 0 ]; then
        verdict=UNKNOWN_STOP
    else
        verdict=DID_NOT_RUN
    fi
    echo "verdict=$verdict judgement=$judgement refusal=$refusal crash=$crash run_evidence=$evidence"
}

# 未判决/崩溃的自证：命令行、退出码、stderr 首行**原样**打出来。
# 这一档存在的理由：classpath 写错时 13 件制品全部 exit=1 且零 refusal 行，
# 那个分布与「13 件全部被拒」一模一样；只有把命令行与 stderr 摆出来才分得清。
unimute_no_judgement_report() {
    local log=$1 exit_code=$2 recipe=${3:-} stderr_file=${4:-} judgement crash headline first_err
    judgement=$(unimute_judgement "$log")
    crash=$(unimute_crash_source "$log")
    case "$judgement" in
        refused)
            headline=$(grep -a -m1 -E "$UNIMUTE_REFUSAL_RE" "$log" 2>/dev/null)
            echo "JUDGEMENT refused 判决行=${headline}"
            return 0
            ;;
        pass)
            headline=$(grep -a -m1 -E "$UNIMUTE_PASS_RE" "$log" 2>/dev/null)
            echo "JUDGEMENT pass 判决行=${headline}"
            return 0
            ;;
    esac
    # 走到这里 = 一条判决行都没有。**没跑起来**，不是被拒绝。
    if [ "$crash" = none ]; then
        echo "NO_JUDGEMENT 没跑起来（stdout 里没有 PASS/REFUSED/refusal 判决行；这不是「被拒绝」，也不是「通过」）"
    else
        first_err=$(grep -a -m1 'Exception in thread "main"' "$log" 2>/dev/null)
        echo "NO_JUDGEMENT 没跑起来（没有判决行）且崩了 crash_source=${crash}；异常首行=${first_err:-none}"
    fi
    echo "  command: $( [ -n "${recipe:-}" ] && [ -f "$recipe" ] && head -1 "$recipe" || echo '（未记录）')"
    echo "  exit:    ${exit_code}"
    echo "  stderr:  $(unimute_first_stderr_line "$stderr_file")"
}

# stderr 首行原样（空文件或没有文件时明确写「空」，不写成空串让人以为缺字段）。
unimute_first_stderr_line() {
    local file=${1:-} line
    if [ -z "$file" ] || [ ! -f "$file" ]; then
        echo '（未单列捕获）'
        return 0
    fi
    line=$(grep -a -m1 -v '^[[:space:]]*$' "$file" 2>/dev/null)
    echo "${line:-（空）}"
}
