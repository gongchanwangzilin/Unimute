#!/usr/bin/env bash
# 判定面**棘轮**：只判三件事，不判别的。
#
#   1. 回归：基线里是 `PLAN_OK`（计划算得出且零缺口）的制品，这一次不是 `PLAN_OK` 了 —— 红，并点名该件、旧判决 → 新判决、新增的码；
#   2. 新增码：这一次出现了基线里没有的码 —— 红，并列出码与第一次出现它的制品；
#   3. 基线过期：这一次是 `PLAN_OK` 而基线没把它登记成 `PLAN_OK` —— 红。第 1 条只看得见基线里登记过的干净件，
#      所以「基线漏登记一件」会让那一件将来掉下来时无人点名（实测：`balm-forge` PASS→PARTIAL 而
#      `regressed=0`）。补法只有带理由 `--update`，把当刻的 PASS 全集登记进去。
#
# **不许拿总数当判据**：条数会随语料与判据口径一起变（实测过一次：9 条降到 1 条，性质却是从「我们的债」
# 变成「把正常模组判死」）。性质才是不变量，所以这里只比「件」与「码」。
#
# 基线（`scripts/judge-baseline.tsv`）的更新必须带理由，像 freeze 那样：
#   bash scripts/judge-ratchet.sh --summary <summary.tsv> --baseline scripts/judge-baseline.tsv \
#        --update --reason "新增 MOD_FOO：…；为什么接受：…"
#
# 用法（判）：
#   bash scripts/judge-ratchet.sh --summary <summary-batch.tsv> [--baseline scripts/judge-baseline.tsv]
# 退出码：0 棘轮未触发 / 3 触发（回归或新码）/ 2 用法错。
set -uo pipefail

USAGE="用法: judge-ratchet.sh --summary <summary.tsv> [--baseline <tsv>] [--update --reason <为什么接受>] [--tree <sha8>]"
BASELINE="scripts/judge-baseline.tsv"
SUMMARY=""
UPDATE=0
REASON=""
TREE=""

fail() { echo "JUDGE_RATCHET_INVALID kind=$1 $2" >&2; exit 2; }

while [ $# -gt 0 ]; do
  case "$1" in
    --summary) [ $# -ge 2 ] || fail "usage" "--summary 缺值"; SUMMARY=$2; shift 2 ;;
    --baseline) [ $# -ge 2 ] || fail "usage" "--baseline 缺值"; BASELINE=$2; shift 2 ;;
    --update) UPDATE=1; shift ;;
    --reason) [ $# -ge 2 ] || fail "usage" "--reason 缺值"; REASON=$2; shift 2 ;;
    --tree) [ $# -ge 2 ] || fail "usage" "--tree 缺值"; TREE=$2; shift 2 ;;
    -h|--help) echo "$USAGE"; exit 2 ;;
    *) echo "$USAGE" >&2; exit 2 ;;
  esac
done

[ -f "$SUMMARY" ] || fail "summary-absent" "读数不存在：$SUMMARY（先跑 scripts/judge-corpus.sh）"

# 读数 → 基线形态：制品 / 判决 / 码集合（逗号分隔，排序；空码留空）。
normalize() { # $1 summary.tsv
  awk -F'\t' 'NR>1 { code=$5; if (code=="") code="-"; print $1"\t"$2"\t"code }' "$1" | sort
}

if [ "$TREE" = "" ]; then
  TREE=$(git rev-parse --short=8 HEAD 2>/dev/null || true)
  [ -n "$TREE" ] || TREE=unknown
fi

if [ "$UPDATE" = 1 ]; then
  case "$REASON" in
    "") echo "JUDGE_RATCHET_INVALID kind=reason-required detail=--update 必须给 --reason（新增了什么码、为什么接受）" >&2; exit 2 ;;
    *[!\ ]*) : ;;
    *) echo "JUDGE_RATCHET_INVALID kind=reason-required detail=一条空白理由不算理由" >&2; exit 2 ;;
  esac
  {
    echo "# judge-surface baseline（scripts/judge-ratchet.sh 读它）"
    echo "# 更新必须带理由：新增/移除了哪些码、为什么接受。格式：制品<TAB>判决<TAB>码"
    echo "# updated.tree=$TREE"
    echo "# updated.reason=$REASON"
    normalize "$SUMMARY"
  } > "$BASELINE"
  echo "judge-ratchet updated baseline=$BASELINE rows=$(( $(grep -vc '^#' "$BASELINE") )) tree=$TREE"
  exit 0
fi

[ -f "$BASELINE" ] || fail "baseline-absent" "基线不存在：$BASELINE（第一次要 --update --reason 生成并提交）"

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT INT TERM
grep -v '^#' "$BASELINE" | sort > "$WORK/base.tsv"
normalize "$SUMMARY" > "$WORK/now.tsv"

# 基线里出现过的码全集（`-` 表示这一件没有码）。
awk -F'\t' '$3 != "-" { n=split($3, cs, ","); for (i=1;i<=n;i++) print cs[i] }' "$WORK/base.tsv" | sort -u > "$WORK/base.codes"

# 回归：基线 PLAN_OK → 现在不是 PLAN_OK（含「这一件不在读数里」）。
awk -F'\t' -v nowf="$WORK/now.tsv" '
  BEGIN { while ((getline line < nowf) > 0) { split(line, p, "\t"); cls[p[1]] = p[2]; code[p[1]] = p[3] } }
  $2 == "PLAN_OK" {
    cur = ($1 in cls) ? cls[$1] : "ABSENT"
    if (cur != "PLAN_OK") printf "REGRESS artifact=%s PLAN_OK -> %s codes=%s\n", $1, cur, (($1 in code) ? code[$1] : "-")
  }' "$WORK/base.tsv" > "$WORK/regressed.txt"

# 新增码：这一次出现的码不在基线码全集里（第一次出现它的制品跟着点名）。
awk -F'\t' -v basef="$WORK/base.codes" '
  BEGIN { while ((getline c < basef) > 0) if (c != "") known[c] = 1 }
  $3 != "-" { if (!($3 in known)) { if (!($3 in first)) first[$3] = $1; seen[$3] = 1 } }
  END { for (c in seen) printf "NEWCODE code=%s first=%s\n", c, first[c] }' "$WORK/now.tsv" | sort > "$WORK/newcodes.txt"

# 基线过期：这一次是 `PLAN_OK`、而基线里这一件不是 `PLAN_OK`（含「基线里根本没这件」）。
# 为什么必须红：基线只登记「当时看起来干净的那几件」时，后出现的干净件在基线里没有 `PLAN_OK` 行，
# 将来它掉下来，上面的 REGRESS 永远不会点名它——实测撞过一次（`balm-forge` batch PASS→PARTIAL，
# 棘轮报 `regressed=0`，因为它那次的 PASS 从没进基线）。所以「基线少登记一件」本身就是缺陷，
# 补法只有一个：带理由 `--update` 把当刻的 PASS 全集登记进去。
awk -F'\t' -v basef="$WORK/base.tsv" '
  BEGIN { while ((getline line < basef) > 0) { split(line, p, "	"); b[p[1]] = p[2] } }
  $2 == "PLAN_OK" { cur = ($1 in b) ? b[$1] : "ABSENT"; if (cur != "PLAN_OK") printf "BASELINE_STALE artifact=%s now=PLAN_OK baseline=%s\n", $1, cur }'   "$WORK/now.tsv" | sort > "$WORK/stale.txt"

regressed=$(grep -c . "$WORK/regressed.txt" || true)
new_codes=$(grep -c . "$WORK/newcodes.txt" || true)
stale=$(grep -c . "$WORK/stale.txt" || true)
baseline_sha=$(sha256sum "$BASELINE" | cut -c1-8)

echo "judge-ratchet regressed=$regressed new_codes=$new_codes baseline_stale=$stale baseline=$baseline_sha tree=$TREE summary=$(basename "$SUMMARY")"
if [ "$regressed" = "0" ] && [ "$new_codes" = "0" ] && [ "$stale" = "0" ]; then
  echo "judge-ratchet ok：没有一件从 PLAN_OK 掉下来，也没有出现基线里没有的码，基线登记了当刻全部零缺口件"
  exit 0
fi

cat "$WORK/regressed.txt" "$WORK/newcodes.txt" "$WORK/stale.txt"
echo "judge-ratchet red：上面每一条要么把干净件弄脏了、要么带来了新码、要么基线漏登记了干净件；"
echo "  确认可以接受就带理由更新基线（--update --reason \"…\"），否则修代码——不许为了让闸变绿去改判据。"
exit 3
