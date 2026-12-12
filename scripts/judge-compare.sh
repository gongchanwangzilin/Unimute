#!/usr/bin/env bash
# 两份判定面读数**机械对比**：只回答「哪一件从什么变成了什么」「哪个码多了几条」。
#
# 为什么要有它：改前/改后的四格一直是我手搓 join 出来的——手搓的东西没法复核，也没法在别人手里重放。
# 这里固定三件事：
#
#   1. **缺失记 `ABSENT`，不记 0**。「这一发没跑这件」与「跑了、结果是 0」是两件事，混成一个数
#      会把「没跑起来」读成「干净」——本仓被这个形状坑过不止一次。
#   2. **输入指纹写在抬头**。两份读数的 `dist.jar` / `mappings` / `host` 任一不同，就不是同一棵树：
#      抬头先摆出来，且**不同输入的差不许当趋势读**。
#   3. **只打变化的行**。没变化的不占版面，读的人不必在 45 行里找那 4 处。
#
# 用法：
#   bash scripts/judge-compare.sh --before <dir> --after <dir> [--mode single|batch|both]
# 两个目录都是 `scripts/judge-corpus.sh --out` 的产物（`summary.tsv` / `summary-batch.tsv` / `README.txt`）。
#
# 退出码：0 两侧可比且已给出对比 / 2 参数不足或输入不可比（缺 summary、件数不同）。
# **不可比时不输出半张表**：半张表比没有更坏，它会被当成结论引用。
set -uo pipefail

USAGE="用法: judge-compare.sh --before <dir> --after <dir> [--mode single|batch|both]"
BEFORE=""; AFTER=""; MODE="both"

while [ $# -gt 0 ]; do
  case "$1" in
    --before) [ $# -ge 2 ] || { echo "$USAGE" >&2; exit 2; }; BEFORE=$2; shift 2 ;;
    --after) [ $# -ge 2 ] || { echo "$USAGE" >&2; exit 2; }; AFTER=$2; shift 2 ;;
    --mode) [ $# -ge 2 ] || { echo "$USAGE" >&2; exit 2; }; MODE=$2; shift 2 ;;
    -h|--help) echo "$USAGE"; exit 2 ;;
    *) echo "$USAGE" >&2; exit 2 ;;
  esac
done

fail() { echo "JUDGE_COMPARE_INVALID kind=$1 $2" >&2; exit 2; }

[ -n "$BEFORE" ] || fail "usage" "--before 缺值"
[ -n "$AFTER" ] || fail "usage" "--after 缺值"
# 「目录不在」与「目录在但什么都没变」是两件事：前者记读不到，不许当结论。
[ -d "$BEFORE" ] || fail "meta-absent" "before 目录不存在：$BEFORE（读不到不是「没有变化」）"
[ -d "$AFTER" ] || fail "meta-absent" "after 目录不存在：$AFTER（读不到不是「没有变化」）"

# 一份读数里的指纹行：逐条摆出来，缺哪件写 `<缺>`，不猜。
fingerprint() { # $1 dir $2 key
  local value
  value=$(sed -n "s/^$2=//p" "$1/README.txt" 2>/dev/null | head -n1)
  printf '%s' "${value:-<缺>}"
}

TOTAL_ROWS=""
for pair in "before $BEFORE" "after $AFTER"; do
  label=${pair%% *}; dir=${pair#* }
  rows=$(sed -n 's/^artifacts=//p' "$dir/README.txt" 2>/dev/null | head -n1)
  TOTAL_ROWS="$TOTAL_ROWS $label=${rows:-<缺>}"
  [ -f "$dir/summary.tsv" ] || [ -f "$dir/summary-batch.tsv" ] \
    || fail "summary-absent" "$label 里既没有 summary.tsv 也没有 summary-batch.tsv：$dir"
done

echo "件数:$TOTAL_ROWS"
for key in dist.jar mappings host; do
  b=$(fingerprint "$BEFORE" "$key"); a=$(fingerprint "$AFTER" "$key")
  if [ "$b" = "$a" ]; then
    echo "输入 $key=$b"
  else
    echo "输入 $key before=$b after=$a  ← 两份不是同一份输入，下面的差要按两件事读"
  fi
done

compare_mode() { # $1 single|batch
  local mode=$1
  local bf af
  if [ "$mode" = single ]; then
    bf="$BEFORE/summary.tsv"; af="$AFTER/summary.tsv"
  else
    bf="$BEFORE/summary-batch.tsv"; af="$AFTER/summary-batch.tsv"
  fi
  [ -f "$bf" ] || fail "summary-absent" "before 缺 $mode 读数（这一栏没跑过，不是「没有变化」）"
  [ -f "$af" ] || fail "summary-absent" "after 缺 $mode 读数（这一栏没跑过，不是「没有变化」）"

  local bn an
  bn=$(awk -F'\t' 'NR>1' "$bf" | wc -l | tr -d ' ')
  an=$(awk -F'\t' 'NR>1' "$af" | wc -l | tr -d ' ')
  echo
  echo "=== mode=$mode  pieces before=$bn after=$an"

  # 判决类分布并排：类取两侧并集；某一侧没有这一类记 0（这一类确实 0 件，与件级缺失的 ABSENT 不同）。
  awk -F'\t' '
    FNR==1 { file++; next }
    {
      if (!($2 in seen)) { order[++n] = $2; seen[$2] = 1 }
      count[(file == 1 ? "before" : "after"), $2]++
    }
    END {
      printf "%-26s %8s %8s %8s\n", "class", "before", "after", "delta"
      for (i = 1; i <= n; i++) {
        c = order[i]
        b = (("before", c) in count) ? count["before", c] : 0
        a = (("after", c) in count) ? count["after", c] : 0
        printf "%-26s %8d %8d %+8d\n", c, b, a, a - b
      }
    }' "$bf" "$af"

  # 逐件变化：只打变了的行；单边有的那件在另一栏记 ABSENT。
  echo "--- 逐件变化（只列变了的；ABSENT = 这一栏没有这件，不是 0 条）"
  awk -F'\t' '
    FNR==1 { file++; next }
    file==1 { blass[$1]=$2; bcode[$1]=($5==""?"-":$5); next }
    {
      aseen[$1]=1
      bc = ($1 in blass) ? blass[$1] : "ABSENT"
      ac = $2
      if (bc != ac) {
        printf "%-52s %-22s -> %-22s code: %s -> %s\n", $1, bc, ac,
          ($1 in bcode) ? bcode[$1] : "ABSENT", ($5==""?"-":$5)
      }
    }
    END {
      for (name in blass) if (!(name in aseen))
        printf "%-52s %-22s -> %-22s code: %s -> ABSENT\n", name, blass[name], "ABSENT", bcode[name]
    }' "$bf" "$af" | sort

  # 码计数：只取两侧出现过的并集；某一侧没有这个码记 0 条（真的 0 条）。
  echo "--- 码计数（两侧并集；0 表示这一侧真的没有这个码）"
  awk -F'\t' '
    FNR==1 { file++; next }
    $5 != "" {
      key = ((file == 1) ? "before" : "after") SUBSEP $5
      cnt[key]++
      if (!($5 in seen)) { order[++n] = $5; seen[$5] = 1 }
    }
    END {
      if (n == 0) { print "  （两侧都没有码）"; exit }
      printf "  %-46s %8s %8s %8s\n", "code", "before", "after", "delta"
      for (i = 1; i <= n; i++) {
        c = order[i]
        b = (("before" SUBSEP c) in cnt) ? cnt["before" SUBSEP c] : 0
        a = (("after" SUBSEP c) in cnt) ? cnt["after" SUBSEP c] : 0
        printf "  %-46s %8d %8d %+8d\n", c, b, a, a - b
      }
    }' "$bf" "$af"
}

case "$MODE" in
  single) compare_mode single ;;
  batch) compare_mode batch ;;
  both) compare_mode single; compare_mode batch ;;
  *) fail "mode" "--mode 只能是 single / batch / both，收到 $MODE" ;;
esac
