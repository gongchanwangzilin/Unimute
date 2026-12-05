#!/usr/bin/env bash
# 连续三次冷启动的驱动器：同一份 dist、同一份 mods、同一份 argv，串行跑三次。
#
# 为什么要独立 run 目录：复用同一个目录是「同一份世界被读三次」，证不了冷启动；三次都必须是新目录。
# 为什么任一次崩就停：「第三次崩了但前两次好」这种叙事不许有——那正是稳定性最容易被糊过去的地方。
#
# 每次只采三条判据（从 sandbox-run 的 `SANDBOX_VERDICT` 里取，不另算一套）：
#   atlas=12         原版一轮的图集条数
#   spawn=…          出生区百分比单调递增且到过下限（`--spawn-floor`，默认 90）
#   main_exceptions=0 没有 `Exception in thread "main"`
# 外加我们自己的判决行（`verdict=RAN`）。
#
# 用法：bash scripts/consecutive-starts.sh --entry-jar <jar> [--sandbox <dir>] [--runs 3] [--spawn-floor 90]
#        [--timeout 240] [--game-arg <arg>]… [--mod-mappings <tiny>]… [--quickplay <world>] [--no-run]
#   --no-run 只打印三次的计划（argv 与各自的 run 目录），并核「游戏参数在 --jvm-arg 之后」这条位置判据，不启动任何 MC。
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
RUNNER=$HERE/sandbox-run.sh
SANDBOX=${SANDBOX:-$HOME/.capy/work/mc-sandbox}
RUNS=3
FLOOR=90
TIMEOUT=240
NO_RUN=0
ENTRY_JAR_ARG=""
PASS_ARGS=()

fail() { echo "CONSECUTIVE_STARTS_FAILED kind=$1 $2" >&2; exit 2; }

while [ "$#" -gt 0 ]; do
    case "$1" in
        --entry-jar) ENTRY_JAR_ARG=${2:-}; shift 2 ;;
        --sandbox) SANDBOX=${2:-}; shift 2 ;;
        --runs) RUNS=${2:-}; shift 2 ;;
        --spawn-floor) FLOOR=${2:-}; shift 2 ;;
        --timeout) TIMEOUT=${2:-}; shift 2 ;;
        --quickplay|--mod-mappings|--game-arg|--extra-jvm-arg)
            PASS_ARGS+=("$1" "${2:-}"); shift 2 ;;
        --no-run) NO_RUN=1; shift ;;
        -h|--help) sed -n '2,20p' "$0"; exit 0 ;;
        *) fail "usage" "不认识的参数：$1" ;;
    esac
done

[ -n "$ENTRY_JAR_ARG" ] || fail "usage" "缺 --entry-jar <发布用的入口 jar>"
[ -f "$RUNNER" ] || fail "no-runner" "$RUNNER 不存在"
case "$RUNS" in ''|*[!0-9]*) fail "usage" "--runs 必须是正整数：$RUNS" ;; esac
[ "$RUNS" -ge 1 ] || fail "usage" "--runs 至少 1"

# 三次的 argv 完全相同，**只有** run 目录与日志名不同：这是「同一输入、三次冷启动」的全部含义。
base_args=(--sandbox "$SANDBOX" --entry-jar "$ENTRY_JAR_ARG" --timeout "$TIMEOUT")
base_args+=(${PASS_ARGS[@]+"${PASS_ARGS[@]}"})

if [ "$NO_RUN" = "1" ]; then
    echo "CONSECUTIVE_STARTS plan=no-run runs=$RUNS sandbox=$SANDBOX spawn_floor=$FLOOR timeout=${TIMEOUT}s"
    i=1
    while [ "$i" -le "$RUNS" ]; do
        log="$SANDBOX/out/consecutive-$i.log"
        echo "PLAN run=$i runner=\"$RUNNER ${base_args[*]} --log $log\""
        echo "PLAN run=$i sandbox_root=$SANDBOX/s$i（RUN_DIR 因此是 $SANDBOX/s$i/run，与其它两次不同）"
        echo "PLAN run=$i shared_by_symlink=meta,tools"
        i=$((i + 1))
    done
    # 位置判据：游戏参数必须排在 `--jvm-arg` 之后。这条在 dry run 里可核，且只有真打印出来才算核过。
    if out=$(bash "$RUNNER" --no-run "${base_args[@]}" --log "$SANDBOX/out/consecutive-plan.log" 2>&1); then
        cmd=$(printf '%s\n' "$out" | tail -1)
        case "$cmd" in
            *--jvm-arg*--game-arg*) echo "PLAN position_check=ok game_args_after_jvm_args=yes" ;;
            *--game-arg*) echo "PLAN position_check=FAILED reason=--game-arg 出现在 --jvm-arg 之前或 jvm-arg 缺席" ;;
            *) echo "PLAN position_check=skipped reason=本次没有 --game-arg（旧调用方式：命令行不带游戏参数）" ;;
        esac
        echo "PLAN boot_cmd_tail=$(printf '%s' "$cmd" | tr ' ' '\n' | tail -3 | tr '\n' ' ')"
    else
        echo "PLAN position_check=skipped reason=sandbox-run --no-run 未通过前置检查（缺 build/classes 或入口 jar 不存在）"
    fi
    exit 0
fi


# `sandbox-run.sh` 的 RUN_DIR 是固定的 `$SANDBOX/run`，所以「三次各自独立的 run 目录」只能靠
# **每次一个沙箱根** + `meta`/`tools` 共享（符号链接）。链接建不出来就停下报 kind=layout，
# 绝不退回「三次共用同一个 run/」——那是同一份世界被读三次，证不了冷启动。
prepare_run_layout() {
    local root=$1
    mkdir -p "$root/run" || return 1
    local link
    for link in meta tools; do
        [ -e "$SANDBOX/$link" ] || continue
        [ -e "$root/$link" ] && continue
        ln -s "$SANDBOX/$link" "$root/$link" 2>/dev/null || return 2
    done
    return 0
}

ok=0
failed_at=""
rows=()
i=1
while [ "$i" -le "$RUNS" ]; do
    log="$SANDBOX/out/consecutive-$i.log"
    mkdir -p "$(dirname "$log")"
    root="$SANDBOX/s$i"
    prepare_run_layout "$root" || fail "layout" "建不出 $root（run/ 或 meta/tools 的符号链接）；拒绝退回共用 $SANDBOX/run"
    echo "CONSECUTIVE_STARTS run=$i start log=$log game_dir=$root/run"
    run_args=()
    k=0
    while [ "$k" -lt "${#base_args[@]}" ]; do
        if [ "${base_args[$k]}" = "--sandbox" ]; then
            run_args+=(--sandbox "$root")
            k=$((k + 2))
            continue
        fi
        run_args+=("${base_args[$k]}")
        k=$((k + 1))
    done
    bash "$RUNNER" "${run_args[@]}" --log "$log"
    rc=$?
    line=$(grep -a 'SANDBOX_VERDICT' "$log" 2>/dev/null | tail -1)
    verdict=$(printf '%s' "$line" | grep -o 'verdict=[A-Z_]*' | cut -d= -f2)
    atlas=$(printf '%s' "$line" | grep -o 'atlas=[0-9]*' | cut -d= -f2)
    spawn=$(printf '%s' "$line" | grep -o 'spawn=[0-9]*' | cut -d= -f2)
    exc=$(printf '%s' "$line" | grep -o 'main_exceptions=[0-9]*' | cut -d= -f2)
    # 链接期异常单独数：它们不进 `main_exceptions`（不是抛在 main 上），却同样是「跑起来了然后炸」。
    linkerr=$(grep -a -cE 'VerifyError|AbstractMethodError|IncompatibleClassChangeError|NoSuchMethodError' "$LOG" 2>/dev/null)
    last_spawn=$(grep -a -o -E 'Preparing spawn area: [0-9]+%|准备生成区域中[:：] *[0-9]+%' "$log" 2>/dev/null | grep -o -E '[0-9]+%' | tail -1 | tr -d '%')
    good=yes
    [ "${verdict:-}" = "RAN" ] || good=no
    [ "${atlas:-0}" = "12" ] || good=no
    [ "${exc:-1}" = "0" ] || good=no
    [ "${linkerr:-1}" = "0" ] || good=no
    [ -n "${last_spawn:-}" ] && [ "${last_spawn:-0}" -ge "$FLOOR" ] || good=no
    rows+=("run=$i rc=$rc verdict=${verdict:-none} atlas=${atlas:-none} spawn=${spawn:-none} last_spawn=${last_spawn:-none}% main_exceptions=${exc:-none} link_errors=${linkerr:-none} ok=$good")
    if [ "$good" = "yes" ]; then
        ok=$((ok + 1))
    else
        failed_at=$i
        break
    fi
    i=$((i + 1))
done

echo "=== 三次结果 ==="
printf '%s\n' "${rows[@]}"
if [ -n "$failed_at" ]; then
    echo "CONSECUTIVE_STARTS ok=$ok/$RUNS failed_at=$failed_at"
    exit 1
fi
echo "CONSECUTIVE_STARTS ok=$ok/$RUNS"
