#!/usr/bin/env bash
# 提交正文 trailer 闸门（**服务端**）。只判调用方给的区间，不扫全历史。
#
# 为什么必须有这一道，而不是靠本地钩子（2026-12-04 实测）：
#   1. 这台设备上的 `git commit` **自己会往正文末尾加** `Co-authored-by: capy-ai[bot] <…>`；
#      临时仓里一个钩子都没有，照样被注入。
#   2. `git commit-tree` 不走钩子，`gh pr merge` 的 merge commit 在 GitHub 侧生成。
#   3. 共享仓 `.git/hooks/commit-msg` 做的是**剥离**，只在共享仓里生效。
#   ⇒ 「本地钩子」这道防线在两条路上同时不成立，署名在共享仓之外一定会进历史。
#
# 入口（两个输入面互斥：一个只读 git 对象，一个只读日志文本）：
#   bash scripts/check-commit-trailers.sh <base-sha|ROOT> <head-sha>              # 闸门 = --render
#   bash scripts/check-commit-trailers.sh --render <base-sha|ROOT> <head-sha>     # 只读 git 对象
#   bash scripts/check-commit-trailers.sh --check <日志>                          # 只读日志，不跑 git
#
# git 面（--render / 裸区间）三态退出：
#   0 判过，区间内无该 trailer → TRAILER_CHECK range=… commits=N trailers=0 result=OK
#   1 判过，命中               → 逐条 TRAILER sha=… line=<原文>，末行 … result=FAIL
#   2 没判成                  → TRAILER_CHECK kind=<五种之一> … release=none
#        kind=usage           参数个数/子命令不对
#        kind=rev-unresolved  base 或 head 解析不到一个 commit（**浅 clone 里 base 不可见也走到这一档**）
#        kind=range-empty     base 与 head 之间零提交（零提交与「干净」在字节上一样，分不清就不许写绿）
#        kind=rev-list-failed `git rev-list` 自己失败（环境坏，不是判据红）
#        kind=log-failed      某个提交的正文取不出来（环境坏，不是判据红）
#
# `commits=N` 在浅 clone 里是**下界**，不是全量。本 clone 实测（2026-12-04）：
# `git rev-parse --is-shallow-repository` = **true**，graft 点在 `b3f3c451`
# （first-parent 只到 `1f884ea3 Initial commit`，此刻在 main 上量到 789 条）。
# 所以别拿这个数当分母，也别拿它跟另一份清单比总数——换一棵完整的树才谈得上全量。
# 同理，`fetch-depth` 不够时 base 不在对象库里，判区间前会直接 `kind=rev-unresolved`：
# 那个红读起来像「没判成」，实际是我们没给 git 对象，**不是制品/提交的问题**。
#
# 日志面（--check）三态退出：从**日志文本**重新推同一个判决，不碰 git。
#   0/1 与日志里的 TRAILER_CHECK 判决一致；2 = 日志里没有可用判决（没跑起来）或判决自相矛盾。
#   kind=log-unreadable | no-decision | decision-inconsistent
#
# 判据只有一处（TRAILER_SUBJECT_RE）。反面对照用例把它改成空串——那等于「任何 co-author」，
# 第 4 条（非 capy-ai 的 co-author 放行）必须因此变红，证明它不是一条恒真断言。
set -uo pipefail

TRAILER_SUBJECT_RE='capy-ai'
TRAILER_KEY_RE='^co-authored-by[[:space:]]*:'

usage() {
    echo "TRAILER_CHECK kind=usage release=none"
    {
        echo "usage:"
        echo "  bash scripts/check-commit-trailers.sh <base-sha|ROOT> <head-sha>"
        echo "  bash scripts/check-commit-trailers.sh --render <base-sha|ROOT> <head-sha>"
        echo "  bash scripts/check-commit-trailers.sh --check <log>"
    } >&2
    exit 2
}

# 没判成：一条带码输出，然后退出 2。detail 允许为空。
fail_kind() {
    local kind=$1
    shift
    local detail=""
    if [ "$#" -gt 0 ]; then
        detail=" $*"
    fi
    echo "TRAILER_CHECK kind=${kind}${detail} release=none"
    exit 2
}

# ---- 日志面：只读一份日志文本 ----
run_check() {
    local log=$1
    if [ ! -f "$log" ]; then
        echo "TRAILER_VERIFY kind=log-unreadable source=${log} release=none"
        exit 2
    fi

    local summary="" hits=0 line
    while IFS= read -r line || [ -n "$line" ]; do
        case "$line" in
            TRAILER_CHECK*) summary=$line ;;
            TRAILER\ *) hits=$((hits + 1)) ;;
        esac
    done < "$log"

    if [ -z "$summary" ]; then
        echo "TRAILER_VERIFY kind=no-decision source=${log} release=none"
        exit 2
    fi

    case "$summary" in
        *"kind="*)
            local kind=${summary#*kind=}
            kind=${kind%% *}
            echo "TRAILER_VERIFY kind=${kind} source=${log} release=none"
            exit 2
            ;;
    esac

    local result=${summary#*result=}
    local commits=${summary#*commits=}
    local declared=${summary#*trailers=}
    if [ "$result" = "$summary" ] || [ "$commits" = "$summary" ] || [ "$declared" = "$summary" ]; then
        echo "TRAILER_VERIFY kind=decision-inconsistent source=${log} release=none"
        exit 2
    fi
    result=${result%% *}
    commits=${commits%% *}
    declared=${declared%% *}
    case "$commits" in ''|*[!0-9]*) commits=invalid ;; esac
    case "$declared" in ''|*[!0-9]*) declared=invalid ;; esac
    if [ "$commits" = invalid ] || [ "$declared" = invalid ]; then
        echo "TRAILER_VERIFY kind=decision-inconsistent source=${log} release=none"
        exit 2
    fi

    case "$result" in
        OK)
            if [ "$declared" -eq 0 ] && [ "$hits" -eq 0 ]; then
                echo "TRAILER_VERIFY result=OK commits=${commits} trailers=0 source=${log}"
                exit 0
            fi
            ;;
        FAIL)
            if [ "$declared" -gt 0 ] && [ "$declared" -eq "$hits" ]; then
                echo "TRAILER_VERIFY result=FAIL commits=${commits} trailers=${declared} source=${log}"
                exit 1
            fi
            ;;
    esac

    echo "TRAILER_VERIFY kind=decision-inconsistent source=${log} release=none"
    exit 2
}

# ---- git 面：只读 git 对象 ----
run_render() {
    if [ "$#" -ne 2 ]; then
        usage
    fi
    local base=$1 head=$2

    local head_full
    head_full=$(git rev-parse --verify --quiet "${head}^{commit}" 2>/dev/null) || head_full=""
    if [ -z "$head_full" ]; then
        fail_kind rev-unresolved "rev=${head}"
    fi

    local range_label sha_list
    if [ "$base" = "ROOT" ]; then
        # 只判一条：head 自己。照实写 range=ROOT..<head>。
        range_label="ROOT..${head}"
        sha_list=$head_full
    else
        local base_full
        base_full=$(git rev-parse --verify --quiet "${base}^{commit}" 2>/dev/null) || base_full=""
        if [ -z "$base_full" ]; then
            fail_kind rev-unresolved "rev=${base}"
        fi
        range_label="${base}..${head}"
        # 按 sha 排序：`git rev-list` 对同一秒创建的多条提交的次序不保证跨进程稳定，
        # 而判据要求「两次运行逐行 diff 为空」。排序把次序这件事从 git 手里拿走。
        sha_list=$(git rev-list "${base_full}..${head_full}" | LC_ALL=C sort)
        local rc=$?
        if [ "$rc" -ne 0 ]; then
            fail_kind rev-list-failed "range=${range_label}"
        fi
        if [ -z "$sha_list" ]; then
            fail_kind range-empty "range=${range_label}"
        fi
    fi

    local commits=0 trailers=0 sha msg tline rc
    while IFS= read -r sha; do
        [ -n "$sha" ] || continue
        commits=$((commits + 1))
        msg=$(git log -1 --format=%B "$sha" 2>/dev/null)
        rc=$?
        if [ "$rc" -ne 0 ]; then
            fail_kind log-failed "sha=${sha}"
        fi
        while IFS= read -r tline; do
            [ -n "$tline" ] || continue
            trailers=$((trailers + 1))
            printf 'TRAILER sha=%s line=%s\n' "$sha" "$tline"
        done < <(printf '%s\n' "$msg" | grep -Ei "${TRAILER_KEY_RE}.*${TRAILER_SUBJECT_RE}" || true)
    done <<< "$sha_list"

    if [ "$trailers" -eq 0 ]; then
        echo "TRAILER_CHECK range=${range_label} commits=${commits} trailers=0 result=OK"
        exit 0
    fi
    echo "TRAILER_CHECK range=${range_label} commits=${commits} trailers=${trailers} result=FAIL"
    exit 1
}

mode=render
case "${1:-}" in
    --render) mode=render; shift ;;
    --check) mode=check; shift ;;
    --*) usage ;;
esac

if [ "$mode" = check ]; then
    if [ "$#" -ne 1 ]; then
        usage
    fi
    run_check "$1"
fi
run_render "$@"
