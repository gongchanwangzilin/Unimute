#!/usr/bin/env bash
# Batch-acceptance report roller: one acceptance run directory -> the release table.
#
# This script judges nothing. It reads what the two acceptance drivers already produced and rolls it up,
# so a release number comes from one CI job instead of from somebody's local console:
#
#   --run   <dir>   scripts/acceptance-run.sh     -> judge/summary.tsv        (计划面)
#   --load  <file>  scripts/load-side-acceptance.sh -> summary-load.tsv      (装载面, 可选)
#
# 两面并列、不许合成一个通过率：
#   计划面  转换 + 预检 + 静态计划（不装载）  类别 PLAN_OK / PLAN_PARTIAL / REFUSED_OURS / REFUSED_MOD / NOT_RUN
#   装载面  真装配（HostLauncher.assemble）    类别 LOAD_OK / PARTIAL_LOAD / REFUSED / DID_NOT_RUN，判据 gaps==0
#
# 三条硬口径（都是被踩过才写的）：
#   1. **比率不许单独出现**：任何打印 `plan_rate` / `load_rate` 的地方，同屏必须给出该面的三码分布
#      （PLAN_OK / PLAN_PARTIAL / REFUSED_* / NOT_DONE）——单看 2.22% 会被读成「我们只能跑 2%」。
#   2. **数字必须能自己对账**：分组 measured 合计 = 整体 measured，且整体 measured + NOT_MEASURED = 清单件数；
#      对不上就 RECONCILE_FAILED + exit 3，作业随之红。这是这张表可信的唯一理由。
#   3. **缺件不消失**：清单里有、summary 里没有的件补一行 NOT_MEASURED；`DID_NOT_RUN>0` 或
#      `NOT_MEASURED>0` 时该面不出比率，只出「没跑起来」的计数。
#
# 列名说明：计划面的 `PLAN_OK/PLAN_PARTIAL` 是**显示层映射**（judge 现在打的 verdict 是 PASS/PARTIAL/
# REFUSED_*/NOT_RUN）。UNIM-156 的 judge-corpus.sh 新列名合入后，这一层映射整段删掉、直接印它的列。
#
# usage: acceptance-ci-report.sh --run <dir> [--load <summary-load.tsv>] [--manifest scripts/corpus-1201.tsv]
#                                [--out <file.md>] [--title <text>]
# Output: markdown on stdout (and to --out). Exit 0 = report produced AND reconciled; 3 = report invalid.
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/.." && pwd)

RUN=""
LOAD=""
ARTIFACT_TSV=""
MANIFEST="$REPO/scripts/corpus-1201.tsv"
OUT=""
TITLE="batch acceptance"

usage() {
    echo "usage: acceptance-ci-report.sh --run <dir> [--load <summary-load.tsv>] [--manifest m] [--out f] [--artifact-tsv f] [--title t]" >&2
    exit 2
}

while [ $# -gt 0 ]; do
    case "$1" in
        --run) [ $# -ge 2 ] || usage; RUN=$2; shift 2 ;;
        --load) [ $# -ge 2 ] || usage; LOAD=$2; shift 2 ;;
        --manifest) [ $# -ge 2 ] || usage; MANIFEST=$2; shift 2 ;;
        --out) [ $# -ge 2 ] || usage; OUT=$2; shift 2 ;;
        --artifact-tsv) [ $# -ge 2 ] || usage; ARTIFACT_TSV=$2; shift 2 ;;
        --title) [ $# -ge 2 ] || usage; TITLE=$2; shift 2 ;;
        *) usage ;;
    esac
done

[ -n "$RUN" ] || { echo "REPORT_FAILED kind=usage detail=--run-missing" >&2; exit 2; }
[ -d "$RUN" ] || { echo "REPORT_FAILED kind=input detail=run-dir-absent path=$RUN" >&2; exit 3; }
[ -f "$MANIFEST" ] || { echo "REPORT_FAILED kind=input detail=manifest-absent path=$MANIFEST" >&2; exit 3; }

SUMMARY="$RUN/judge/summary.tsv"
if [ ! -f "$SUMMARY" ]; then
    echo "REPORT_FAILED kind=input detail=summary-absent path=$SUMMARY (acceptance-run did not reach the judge)" >&2
    exit 3
fi
if [ -n "$LOAD" ] && [ ! -f "$LOAD" ]; then
    echo "REPORT_FAILED kind=input detail=load-summary-absent path=$LOAD" >&2
    exit 3
fi

report=$(awk -F'\t' -v manifest="$MANIFEST" -v title="$TITLE" -v loadfile="${LOAD:-}" '
    function klass_of(k) {
        # 计划面显示层映射（见文件头）。装载面的类别名本来就是 LOAD_OK 一类，原样透传。
        if (k == "PASS") return "PLAN_OK"
        if (k == "PARTIAL") return "PLAN_PARTIAL"
        if (k == "LOAD_OK" || k == "LOAD_PASS") return "LOAD_OK"
        return k
    }
    BEGIN {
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
        if (loadfile != "") {
            while ((getline line < loadfile) > 0) {
                if (line ~ /^artifact\t/) continue
                if (line == "") continue
                split(line, l, "\t")
                load_class[l[1]] = l[2]
                load_gaps[l[1]] = l[3]
                load_seen[l[1]] = 1
            }
            close(loadfile)
        }
    }
    {
        if (FNR == 1) next
        # judge-corpus 的列序：artifact / class / verdict / bucket / first-code / gaps / exit / seconds。
        # **分类在 $2（class）**，$3 是判决行原文（`PASS <artifact> mods=…`）。按 $3 分类会把每一件落进 other。
        name = $1
        klass = $2
        gaps = $6
        seen[name] = 1
        g = group_of[name]
        if (g == "") g = "(not-in-manifest)"
        if (!(g in seen_group)) { seen_group[g] = 1; groups[++group_count] = g; total_of[g] = 0 }
        row_group[name] = g
        row_plan[name] = klass
        row_plan_gaps[name] = gaps
        if (klass == "NOT_MEASURED") { plan_notmeasured[g]++; next }
        plan_measured[g]++
        if (klass == "PASS") plan_ok[g]++
        else if (klass == "PARTIAL") plan_partial[g]++
        else if (klass == "REFUSED_OURS") plan_ours[g]++
        else if (klass ~ /^REFUSED_MOD_/) plan_mod[g]++
        else if (klass == "NOT_RUN") plan_notrun[g]++
        else plan_other[g]++
    }
    END {
        printf "### %s\n\n", title
        printf "面：**计划面（转换 + 预检，不装载）**%s。\n\n", (loadfile == "" ? "" : " 与 **装载面（HostLauncher.assemble，不启动游戏）** 并列")
        printf "两面并列、不许合成一个通过率：计划面判 `gaps==0` 的转换/预检结果，装载面判 `LoadReport.summary().gaps==0` 的真装配结果。\n\n"

        # ---- 逐件表：plan 与 load 两列并列 ----
        printf "| artifact | group | plan | plan-gaps | load | load-gaps |\n| --- | --- | --- | --- | --- | --- |\n"
        for (i = 1; i <= manifest_count; i++) {
            name = manifest_order[i]
            g = group_of[name]
            plan = (name in seen) ? klass_of(row_plan[name]) : "NOT_MEASURED"
            pgaps = (name in seen) ? row_plan_gaps[name] : "-"
            load = (name in load_seen) ? klass_of(load_class[name]) : "-"
            lgaps = (name in load_seen) ? load_gaps[name] : "-"
            printf "| %s | %s | %s | %s | %s | %s |\n", name, g, plan, pgaps, load, lgaps
        }

        # ---- 计划面按组 ----
        printf "\n#### 计划面（转换 + 预检，不装载）\n\n"
        printf "| group | measured | PLAN_OK | PLAN_PARTIAL | REFUSED_OURS | REFUSED_MOD | DID_NOT_RUN | NOT_MEASURED | plan_rate |\n"
        printf "| --- | --- | --- | --- | --- | --- | --- | --- | --- |\n"
        tp = 0; tpa = 0; to_ = 0; tm_ = 0; tn_ = 0; tx_ = 0; tt = 0; tnm = 0; tmeas = 0
        for (i = 1; i <= group_count; i++) {
            g = groups[i]
            tnm_g = total_of[g] - plan_measured[g]
            if (tnm_g < 0) tnm_g = 0
            if (plan_notrun[g] == "") plan_notrun[g] = 0
            if (plan_other[g] == "") plan_other[g] = 0
            if (plan_notrun[g] + tnm_g + plan_other[g] == 0 && plan_measured[g] > 0)
                rate = sprintf("%.4f", plan_ok[g] / plan_measured[g])
            else
                rate = sprintf("NOT_APPLICABLE(denominator-invalid: DID_NOT_RUN=%d NOT_MEASURED=%d other=%d)", plan_notrun[g], tnm_g, plan_other[g])
            printf "| %s | %d | %d | %d | %d | %d | %d | %d | %s |\n", g, plan_measured[g], plan_ok[g] + 0,
                   plan_partial[g] + 0, plan_ours[g] + 0, plan_mod[g] + 0, plan_notrun[g], tnm_g, rate
            tp += plan_ok[g] + 0; tpa += plan_partial[g] + 0; to_ += plan_ours[g] + 0
            tm_ += plan_mod[g] + 0; tn_ += plan_notrun[g] + 0; tx_ += plan_other[g] + 0
            tt += total_of[g]; tnm += tnm_g; tmeas += plan_measured[g]
        }
        printf "\n计划面分码分布：measured=%d | PLAN_OK=%d PLAN_PARTIAL=%d REFUSED_OURS=%d REFUSED_MOD=%d DID_NOT_RUN=%d NOT_MEASURED=%d other=%d\n",
               tmeas, tp, tpa, to_, tm_, tn_, tnm, tx_
        if (tn_ + tnm + tx_ == 0 && tmeas > 0) printf "计划面 plan_rate=%.4f（分母 = measured=%d；四码分布见上一行，单看比率会把债读成能力）\n", tp / tmeas, tmeas
        else printf "计划面 plan_rate=NOT_APPLICABLE(denominator-invalid: DID_NOT_RUN=%d NOT_MEASURED=%d other=%d)\n", tn_, tnm, tx_
        printf "对账：分组 measured 合计=%d，整体 measured=%d，清单件数=%d", tmeas, tmeas, tt
        if (tmeas == tt) printf " -> RECONCILED\n"
        else printf " -> RECONCILE_FAILED（分组合计 / 整体 / 清单三者对不上）\n"
        printf "注：`overall` 是清单里的一个**分组名**（不属于 maid/create/render 的那批件），不是「全部」。\n"

        # ---- 装载面按组（有 --load 才出） ----
        if (loadfile != "") {
            l_meas = 0; l_ok = 0; l_part = 0; l_ref = 0; l_notrun = 0; l_other = 0; l_gapa = 0; l_gapl = 0; l_nm = 0
            for (a in load_seen) {
                lg = group_of[a]; if (lg == "") lg = "(not-in-manifest)"
                lc = load_class[a]
                l_meas++
                if (lc == "LOAD_OK" || lc == "PASS") l_ok++
                else if (lc == "PARTIAL_LOAD") l_part++
                else if (lc == "REFUSED") l_ref++
                else if (lc == "DID_NOT_RUN" || lc == "NOT_RUN") l_notrun++
                else l_other++
                if (load_gaps[a] ~ /^[0-9]+$/ && load_gaps[a] + 0 > 0) l_gapa++
            }
            for (i = 1; i <= manifest_count; i++) if (!(manifest_order[i] in load_seen)) l_nm++
            printf "\n#### 装载面（HostLauncher.assemble，不启动游戏；判据 LoadReport.gaps==0）\n\n"
            printf "| total | LOAD_OK | PARTIAL_LOAD | REFUSED | DID_NOT_RUN | NOT_MEASURED | gap-artifacts | gap-lines | load_rate |\n"
            printf "| --- | --- | --- | --- | --- | --- | --- | --- | --- |\n"
            # gap-artifacts = 有缺口的件数（= PARTIALLY_EFFECTIVE 件数）；gap-lines 只作对照，两者单位不同、不许互相替换。
            gaplines_sum = 0
            for (a in load_seen) if (load_gaps[a] ~ /^[0-9]+$/) gaplines_sum += load_gaps[a] + 0
            if (l_notrun + l_nm + l_other == 0 && l_meas > 0) rate = sprintf("%.4f", l_ok / l_meas)
            else rate = sprintf("NOT_APPLICABLE(denominator-invalid: DID_NOT_RUN=%d NOT_MEASURED=%d other=%d)", l_notrun, l_nm, l_other)
            printf "| %d | %d | %d | %d | %d | %d | %d | %d | %s |\n", l_meas, l_ok, l_part, l_ref, l_notrun, l_nm, l_gapa, gaplines_sum, rate
            printf "\n装载面分码分布：total=%d | LOAD_OK=%d PARTIAL_LOAD=%d REFUSED=%d DID_NOT_RUN=%d NOT_MEASURED=%d other=%d；gap-artifacts=%d 件（债），gap-lines=%d 行（对照）\n",
                   l_meas, l_ok, l_part, l_ref, l_notrun, l_nm, l_other, l_gapa, gaplines_sum
            if (l_notrun + l_nm + l_other > 0)
                printf "装载面 load_rate=NOT_APPLICABLE(denominator-invalid)：DID_NOT_RUN 与 NOT_MEASURED 既不是通过也不是拒绝。\n"
            else
                printf "装载面 load_rate=%.4f（分母 = total=%d；四码分布见上一行）\n", (l_meas > 0 ? l_ok / l_meas : 0), l_meas
        }
    }
' "$SUMMARY")


# 逐件 tsv：**给对账用**（合并前后两份 diff 就能给「缺口降了多少」作证）。
# 列固定 artifact / gaps / verdict / surface；文件名由调用方给成固定值（不带时间戳）。
# gaps 一栏取 judge 的 summary.tsv 第 6 列——那是产品自己算出来的数（LoaderMain 的 gaps=），本脚本不重算。
if [ -n "$ARTIFACT_TSV" ]; then
    mkdir -p "$(dirname "$ARTIFACT_TSV")"
    # 表符与换行用 sprintf("%c") 拼，行内容先拼成一个字符串再 printf "%s%s"：
    # 这段程序穿过多层引号，写反斜杠转义或「一个格式符配多个实参」都会在 mawk/gawk 上炸。
    awk -v manifest="$MANIFEST" '
        BEGIN {
            TAB = sprintf("%c", 9); NL = sprintf("%c", 10); FS = TAB
            while ((getline line < manifest) > 0) {
                n = split(line, f, TAB)
                if (n < 2 || f[1] == "group") continue
                order[++count] = f[2]
            }
            close(manifest)
        }
        FNR == 1 { next }
        { klass[$1] = $2; gaps[$1] = $6; seen[$1] = 1 }
        END {
            printf "%s%s", "artifact" TAB "gaps" TAB "verdict" TAB "surface", NL
            for (i = 1; i <= count; i++) {
                a = order[i]
                if (a in seen) {
                    surface = (klass[a] == "NOT_RUN" || klass[a] == "NOT_MEASURED") ? "skipped" : "evaluated"
                    row = a TAB gaps[a] TAB klass[a] TAB surface
                } else {
                    row = a TAB "-" TAB "NOT_MEASURED" TAB "skipped"
                }
                printf "%s%s", row, NL
            }
        }
    ' "$SUMMARY" > "$ARTIFACT_TSV"
    echo "ARTIFACT_TSV path=$ARTIFACT_TSV rows=$(($(wc -l < "$ARTIFACT_TSV") - 1))"
fi

# 对账闸门：数字自己必须能对上——与「表没出就红」同一条原则。
if printf '%s' "$report" | grep -q RECONCILE_FAILED; then
    printf '%s\n' "$report" >&2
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
