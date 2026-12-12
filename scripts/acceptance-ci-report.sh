#!/usr/bin/env bash
# Batch-acceptance report roller: one acceptance run directory -> the release table.
#
# This script judges nothing. It reads what `scripts/acceptance-run.sh --group all` already produced
# (`<run>/judge/summary.tsv` + the per-artifact stdout logs) and rolls it up by release group, so the
# numbers in a release report come from one CI job instead of from somebody's local console.
#
# Columns are fixed on purpose, because the project's rule is that a release number must say what it
# counted AND what it could not:
#
#   verdict       PASS / PARTIAL / REFUSED_OURS / REFUSED_MOD_* / NOT_RUN  (from judge-corpus.sh)
#   surface       evaluated | skipped
#                 evaluated = the judge produced a judgement line for this artifact (it really ran);
#                 skipped   = no judgement line (NOT_RUN) or the artifact was never staged
#                             (NOT_MEASURED). "skipped" is not a verdict.
#   NOT_MEASURED  artifacts the manifest lists for that group but the run has no row for
#                 (input missing / not staged). Counted separately, never in the denominator.
#   DID_NOT_RUN   artifacts that were staged but produced no judgement line.
#
# Pass rate rule: printed only when DID_NOT_RUN=0 AND NOT_MEASURED=0 for that group. Otherwise the
# denominator is not established (an artifact that did not run is neither a pass nor a refusal) and
# the cell says so, with the two counts that invalidated it.
#
# usage: acceptance-ci-report.sh --run <acceptance-out>/all [--manifest scripts/corpus-1201.tsv]
#                                [--out <file.md>] [--title <text>]
# Output: markdown on stdout (and to --out when given). Exit 0 = report produced; the report itself
# never decides whether CI is allowed to pass (this job is non-blocking by design).
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/.." && pwd)

RUN=""
MANIFEST="$REPO/scripts/corpus-1201.tsv"
OUT=""
TITLE="batch acceptance"

while [ $# -gt 0 ]; do
    case "$1" in
        --run) [ $# -ge 2 ] || { echo "usage: acceptance-ci-report.sh --run <dir> [--manifest m] [--out f] [--title t]" >&2; exit 2; }; RUN=$2; shift 2 ;;
        --manifest) [ $# -ge 2 ] || { echo "usage: acceptance-ci-report.sh --run <dir> [--manifest m] [--out f] [--title t]" >&2; exit 2; }; MANIFEST=$2; shift 2 ;;
        --out) [ $# -ge 2 ] || { echo "usage: acceptance-ci-report.sh --run <dir> [--manifest m] [--out f] [--title t]" >&2; exit 2; }; OUT=$2; shift 2 ;;
        --title) [ $# -ge 2 ] || { echo "usage: acceptance-ci-report.sh --run <dir> [--manifest m] [--out f] [--title t]" >&2; exit 2; }; TITLE=$2; shift 2 ;;
        *) echo "usage: acceptance-ci-report.sh --run <dir> [--manifest m] [--out f] [--title t]" >&2; exit 2 ;;
    esac
done

[ -n "$RUN" ] || { echo "REPORT_FAILED kind=usage detail=--run-missing" >&2; exit 2; }
[ -d "$RUN" ] || { echo "REPORT_FAILED kind=input detail=run-dir-absent path=$RUN" >&2; exit 3; }
[ -f "$MANIFEST" ] || { echo "REPORT_FAILED kind=input detail=manifest-absent path=$MANIFEST" >&2; exit 3; }

SUMMARY="$RUN/judge/summary.tsv"
if [ ! -f "$SUMMARY" ]; then
    # 没有 summary 就是这一批没有产物：说清是哪一格缺，不给空表冒充「0 件干净」。
    echo "REPORT_FAILED kind=input detail=summary-absent path=$SUMMARY (acceptance-run did not reach the judge)" >&2
    exit 3
fi

report=$(awk -F'\t' -v manifest="$MANIFEST" -v title="$TITLE" '
    BEGIN {
        # 清单：artifact -> group。组序固定，报告每次同一顺序（确定性）。
        while ((getline line < manifest) > 0) {
            n = split(line, f, "\t")
            if (n < 2) continue
            if (f[1] == "group") continue
            group_of[f[2]] = f[1]
            if (!(f[1] in seen_group)) { seen_group[f[1]] = 1; groups[++group_count] = f[1]; total_of[f[1]] = 0 }
            total_of[f[1]]++
            manifest_order[++manifest_count] = f[2]
        }
        close(manifest)
    }
    {
        if (FNR == 1) next
        # 列序是 judge-corpus.sh 定的：artifact / class / verdict / bucket / first-code / gaps / exit / seconds。
        # **分类在 $2（class）**，$3 是判决行原文（形如 `PASS <artifact> mods=…`）。按 $3 分类会把每一件都
        # 落进 other——第一次真实运行就是这么错的（实测 45 件全 other）。
        name = $1
        klass = $2
        verdict = $3
        gaps = $6
        seen[name] = 1
        g = group_of[name]
        if (g == "") g = "(not-in-manifest)"
        if (!(g in seen_group)) { seen_group[g] = 1; groups[++group_count] = g; total_of[g] = 0 }
        rows[++row_count] = name
        row_verdict[name] = klass
        row_gaps[name] = gaps
        row_group[name] = g
        # 「没测到」既不是判决也不进分母：judge 若已把它写成一行（class=NOT_MEASURED），按它的判据统计。
        if (klass == "NOT_MEASURED") { notmeasured_direct[g]++; next }
        measured[g]++
        if (klass == "PASS") pass[g]++
        else if (klass == "PARTIAL") partial[g]++
        else if (klass == "REFUSED_OURS") ours[g]++
        else if (klass ~ /^REFUSED_MOD_/) mod[g]++
        else if (klass == "NOT_RUN") notrun[g]++
        else other[g]++
    }
    END {
        printf "### %s\n\n", title
        # 面必须写在标题上：这张表是**计划面**（转换 + 预检，不装载）。运行期「装载 + 零缺口」的
        # PLAN_OK 只存在于 LoadReport 那条线，脚本侧没有——把两者混成一个数就是拿计划面冒充装载面。
        printf "面：**计划面（转换 + 预检，不装载）**。本表不含运行期装载的判定；装载面见 LoadReport 那条线。\n\n"

        # 逐件表：清单顺序，缺行补 NOT_MEASURED——缺一件就少一个分母，不许悄悄消失。
        printf "| artifact | group | gaps | verdict | surface |\n| --- | --- | --- | --- | --- |\n"
        for (i = 1; i <= manifest_count; i++) {
            name = manifest_order[i]
            g = group_of[name]
            if (name in seen) {
                v = row_verdict[name]
                surface = (v == "NOT_RUN" || v == "NOT_MEASURED") ? "skipped" : "evaluated"
                printf "| %s | %s | %s | %s | %s |\n", name, g, row_gaps[name], v, surface
            } else {
                printf "| %s | %s | - | NOT_MEASURED | skipped |\n", name, g
            }
        }
        for (i = 1; i <= row_count; i++) {
            name = rows[i]
            if (group_of[name] != "") continue
            printf "| %s | %s | %s | %s | evaluated |\n", name, row_group[name], row_gaps[name], row_verdict[name]
        }

        # 分组汇总：PASS / PARTIAL(我方债) / REFUSED_MOD / DID_NOT_RUN / NOT_MEASURED 分列。
        # 列名走计划面词表：PLAN_OK / PLAN_PARTIAL / REFUSED_* / NOT_MEASURED。judge 现在打的 verdict 是
        # PASS / PARTIAL / REFUSED_* / NOT_RUN，这里只做**显示层的一一映射**，不定义第二套语义；
        # UNIM-156 的 judge-corpus.sh 新列名合入后，这一层映射整段删掉、直接印它的列。
        printf "\n| group | measured | PLAN_OK | PLAN_PARTIAL | REFUSED_OURS | REFUSED_MOD | DID_NOT_RUN | NOT_MEASURED | plan_rate |\n"
        printf "| --- | --- | --- | --- | --- | --- | --- | --- | --- |\n"
        tm = 0; tp = 0; tpa = 0; tmo = 0; tn = 0; tx = 0; tt = 0; tnm = 0
        for (i = 1; i <= group_count; i++) {
            g = groups[i]
            # 两种来源同一个口径：judge 明写 NOT_MEASURED 的行 + 清单有而 summary 没有的件；都不进分母。
            # 清单件数 - 已测 = 没测到的件数。judge 明写 NOT_MEASURED 的行同样不计入 measured，
            # 所以这一条式子已经包含它们；再加一次就是同一件数两遍。
            tnm_g = total_of[g] - measured[g]
            if (tnm_g < 0) tnm_g = 0
            if (notrun[g] == "") notrun[g] = 0
            if (other[g] == "") other[g] = 0
            if (notrun[g] + tnm_g + other[g] == 0 && measured[g] > 0)
                rate = sprintf("%.4f", pass[g] / measured[g])
            else
                rate = sprintf("NOT_APPLICABLE(denominator-invalid: DID_NOT_RUN=%d NOT_MEASURED=%d other=%d)", notrun[g], tnm_g, other[g])
            printf "| %s | %d | %d | %d | %d | %d | %d | %d | %s |\n", g, measured[g], pass[g] + 0,
                   partial[g] + 0, ours[g] + 0, mod[g] + 0, notrun[g], tnm_g, rate
            tm += measured[g]; tp += pass[g] + 0; tpa += partial[g] + 0; tmo += mod[g] + 0
            tn += notrun[g] + 0; tx += other[g] + 0; tt += total_of[g]; tnm += tnm_g
        }
        # 对账：分组表的 measured 合计必须等于整体 measured，且整体 measured + NOT_MEASURED 必须等于清单件数。
        # 对不上就是这张表自己算错了——数字必须能对账（与「表没出就红」是同一条原则）。
        grp_measured = 0; for (j = 1; j <= group_count; j++) grp_measured += measured[groups[j]]
        printf "\n对账：分组 measured 合计=%d，整体 measured=%d，清单件数=%d", grp_measured, tm, tt
        if (grp_measured == tm && tm + tnm == tt) printf " -> RECONCILED\n"
        else printf " -> RECONCILE_FAILED（分组合计 / 整体 / 清单三者对不上）\n"
        printf "\n整体：manifest=%d measured=%d PLAN_OK=%d PLAN_PARTIAL=%d REFUSED_MOD=%d DID_NOT_RUN=%d NOT_MEASURED=%d",
               tt, tm, tp, tpa, tmo, tn, tnm
        if (tn + tnm + tx == 0 && tm > 0) printf " plan_rate=%.4f\n", tp / tm
        else printf " plan_rate=NOT_APPLICABLE(denominator-invalid)\n"
        printf "逐件表的 verdict 一栏是 judge 的原词（PASS / PARTIAL / REFUSED_* / NOT_RUN），不在这里改写。\n"
        printf "\n注：`overall` 是清单里的一个**分组名**（不属于 maid/create/render 的那批件），不是「全部」；全部件数见「整体」那行。 "
        if (tn + tnm + tx > 0)
            printf "\n**本批分母不成立**：DID_NOT_RUN 与 NOT_MEASURED 不是判决，既不算通过也不算拒绝。先修输入与命令行，再谈通过率。\n"
    }
' "$SUMMARY")

# 数字必须能自己对账：分组 measured 合计 = 整体 measured，且整体 measured + NOT_MEASURED = 清单件数。
# 对不上就是这张表算错了——与「表没出就红」同一条原则：宁可红，不许给一份自相矛盾的读数。
if printf '%s' "$report" | grep -q RECONCILE_FAILED; then
    printf '%s
' "$report" >&2
    echo "REPORT_FAILED kind=reconcile detail=group-sum-mismatch-or-count-drift" >&2
    exit 3
fi

printf '%s\n' "$report"
if [ -n "$OUT" ]; then
    mkdir -p "$(dirname "$OUT")"
    printf '%s\n' "$report" > "$OUT"
    echo "REPORT_WRITTEN path=$OUT"
fi
exit 0
