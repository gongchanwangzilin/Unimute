#!/usr/bin/env bash
# 装载完整性核对：一条命令跑完「跑产品 → 清点声明 → 核等式」。
#
#   bash tools/completeness/run.sh [--selfcheck] [--out <dir>] [--only <子串>] [--limit N]
#
# 只读：不构建、不碰 git、不写仓库。机器相关的输入一律走环境变量，没有默认值
# （映射表 / version json / 宿主 jar / 语料台账都在各人自己的 ~/.capy/work 下，
# 猜一个默认路径等于拿别人的旧数据当基准）：
#
#   UNIMUTE_CORPUS_LEDGER  UNIMUTE_BOOT_JAR  UNIMUTE_MC_MAPPINGS
#   UNIMUTE_MC_VERSION_JSON  UNIMUTE_MC_HOST_JAR  UNIMUTE_JAVA  UNIMUTE_REPO_ROOT
#   UNIMUTE_OUT（可用 --out 覆盖）
#
# 退出码：0=成功；2=输入缺失；3=自证失败；4=判据自检失败（本次报表不许采信）。
set -uo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# MSYS 的 /c/... 形态喂给 Windows 的 python 会变成 C:\c\...：一律先转成混合路径再传
here_m="$(cygpath -m "$here" 2>/dev/null || printf '%s' "$here")"
OUT="${UNIMUTE_OUT:-}"
ONLY=""
LIMIT=0
SELFCHECK_ONLY=0
while [ $# -gt 0 ]; do
  case "$1" in
    --selfcheck) SELFCHECK_ONLY=1; shift ;;
    --out) OUT="${2:?--out 需要参数}"; shift 2 ;;
    --only) ONLY="${2:?--only 需要参数}"; shift 2 ;;
    --limit) LIMIT="${2:?--limit 需要参数}"; shift 2 ;;
    -h|--help) sed -n '2,18p' "$0"; exit 0 ;;
    *) echo "未知参数: $1" >&2; exit 2 ;;
  esac
done

die() { echo "错误: $*" >&2; exit 2; }
export UNIMUTE_OUT="$OUT"

if [ "$SELFCHECK_ONLY" -eq 1 ]; then
  python "$here_m/selfcheck.py" || exit 4
  exit 0
fi

[ -n "$OUT" ] || die "缺少 --out 或 UNIMUTE_OUT"
for name in UNIMUTE_CORPUS_LEDGER UNIMUTE_BOOT_JAR UNIMUTE_MC_MAPPINGS \
            UNIMUTE_MC_VERSION_JSON UNIMUTE_MC_HOST_JAR UNIMUTE_REPO_ROOT; do
  eval "value=\${$name:-}"
  [ -n "$value" ] || die "缺少环境变量 $name（机器相关的输入没有默认值）"
done
UNIMUTE_JAVA="${UNIMUTE_JAVA:-java}"
[ -x "$UNIMUTE_JAVA" ] || command -v "$UNIMUTE_JAVA" >/dev/null 2>&1 \
  || die "找不到 java: $UNIMUTE_JAVA"

mkdir -p "$OUT"

echo "== 1/3 跑产品路（每件一份 stdout）=="
args=()
[ -n "$ONLY" ] && args+=(--only "$ONLY")
[ "$LIMIT" -gt 0 ] && args+=(--limit "$LIMIT")
python "$here_m/run_product.py" "${args[@]}" || exit 3

echo
echo "== 2/3 独立清点 declared（只读 jar 字节）=="
python "$here_m/inventory.py" ${ONLY:+--only "$ONLY"} || exit 3

echo
echo "== 3/3 核等式 declared == carried + refused =="
python "$here_m/ledger.py" --run "$OUT" || exit 3
python "$here_m/join.py" --run "$OUT" || exit 3

echo
echo "== 判据自检（两向各一条用例）=="
python "$here_m/selfcheck.py" || exit 4
