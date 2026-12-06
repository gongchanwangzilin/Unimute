#!/usr/bin/env bash
# 冒烟判据的可执行形态：一条命令给出「过/不过」，不靠人眼读日志。
#
# 用法：
#   bash scripts/smoke.sh s2 [--log <启动器 stdout 日志>]      # 进世界后标题也改名（#285 之后）
#   bash scripts/smoke.sh s3 [--timeout 240]                   # 三次冷启动（调用 scripts/consecutive-starts.sh）
#
# 日志落盘路径固定：S2 取 `~/.capy/work/smoke/s2-<UTC 时间>.log`（未给 --log 时用它），
# S3 的产物在 `~/.capy/work/smoke/s3-<UTC 时间>/`。固定路径是为了「哪次判据对应哪份日志」永远说得清。
#
# 判据只认日志原文：没有那一行就是没取到，不记通过。
set -u

SMOKE_HOME=${SMOKE_HOME:-$HOME/.capy/work/smoke}
mkdir -p "$SMOKE_HOME" || { echo "SMOKE_FAIL reason=cannot-create-dir dir=$SMOKE_HOME" >&2; exit 3; }
STAMP=$(date -u +%Y%m%dT%H%M%SZ)

fail() { echo "SMOKE_FAIL reason=$1 $2" >&2; exit 3; }

case ${1:-} in
  s2) MODE=s2; shift ;;
  s3) MODE=s3; shift ;;
  *) echo "用法: bash scripts/smoke.sh s2|s3 [选项]" >&2; exit 2 ;;
esac

LOG=""
TIMEOUT=240
while [ $# -gt 0 ]; do
  case $1 in
    --log) LOG=${2:-}; shift 2 ;;
    --log=*) LOG=${1#*=}; shift ;;
    --timeout) TIMEOUT=${2:-240}; shift 2 ;;
    --timeout=*) TIMEOUT=${1#*=}; shift ;;
    *) echo "SMOKE_FAIL reason=unknown-option $1" >&2; exit 2 ;;
  esac
done

if [ "$MODE" = s2 ]; then
  # 四条判据缺一不可；任一条没有原文就判不过，并把它单独指出来。
  if [ -z "${LOG:-}" ]; then
    LOG=$SMOKE_HOME/s2-$STAMP.log
    echo "SMOKE_S2 log=$LOG note=未给 --log：请把启动器 stdout 写到这个固定路径后重跑（本脚本不生成启动器日志）"
    [ -f "$LOG" ] || fail "no-log" "没有 $LOG；这一格是「未取到」，不是通过"
  fi
  [ -f "$LOG" ] || fail "no-log" "日志不存在：$LOG"

  v_manifest=$(grep -c 'UNIMUTE_VERSION version=0\.1\.0-beta1 source=manifest' "$LOG" || true)
  t_set=$(grep -c 'UNIMUTE_TITLE summary .*result=set' "$LOG" || true)
  t_absent=$(grep -c 'UNIMUTE_TITLE summary .*result=absent' "$LOG" || true)
  t_title=$(grep -c 'UNIMUTE_TITLE summary .*title="' "$LOG" || true)
  t_pending=$(grep -c 'UNIMUTE_TITLE pending ' "$LOG" || true)
  t_summary=$(grep -c 'UNIMUTE_TITLE summary ' "$LOG" || true)
  ui_logo=$(grep -c 'UNIMUTE_UI .*logo=1024x256' "$LOG" || true)
  ui_splash=$(grep -c 'UNIMUTE_UI .*splash=unimute-' "$LOG" || true)
  brand=$(grep -o 'Unimute 0\.1\.0-beta1 (1\.20\.1)' "$LOG" | head -n1 || true)

  echo "SMOKE_S2 log=$LOG version.manifest=$v_manifest title.set=$t_set title.absent=$t_absent title.string=$t_title pending=$t_pending summary=$t_summary ui.logo=$ui_logo ui.splash=$ui_splash brand=${brand:-<none>}"

  # 只有 pending、没有 summary：这一格**不是失败，是没跑完**。收尾行由进程退出钩子兜底，
  # 它都不在说明进程被强杀或日志被截断——「没判决行 = 没跑起来」，不许记成「没改名」。
  if [ "$t_summary" -eq 0 ] && [ "$t_pending" -ge 1 ]; then
    fail "no-summary-line" "日志里只有 pending、没有任何 summary 收尾行：记「未跑」，不是失败（$LOG）"
  fi

  rc=0
  [ "$v_manifest" -ge 1 ] || { echo "SMOKE_S2 criterion=version-source-named ok=false"; rc=1; }
  [ "$t_set" -ge 1 ] || { echo "SMOKE_S2 criterion=title-renamed ok=false"; rc=1; }
  [ "$t_absent" -eq 0 ] || { echo "SMOKE_S2 criterion=no-absent ok=false"; rc=1; }
  [ "$t_title" -ge 1 ] || { echo "SMOKE_S2 criterion=title-string ok=false"; rc=1; }
  [ "$ui_logo" -ge 1 ] || { echo "SMOKE_S2 criterion=ui-logo ok=false"; rc=1; }
  [ "$ui_splash" -ge 1 ] || { echo "SMOKE_S2 criterion=ui-splash ok=false"; rc=1; }
  [ -n "$brand" ] || { echo "SMOKE_S2 criterion=brand-string ok=false"; rc=1; }
  [ "$rc" -eq 0 ] || fail "criteria" "见上面逐条 ok=false 的那几行（日志：$LOG）"
  echo "SMOKE_S2 ok=7/7"
  exit 0
fi

# S3：三次冷启动，判据由 consecutive-starts.sh 给（verdict=RAN / crash_source=none / 无新崩溃报告 / 链接错误为 0）。
RUN=$SMOKE_HOME/s3-$STAMP
mkdir -p "$RUN" || fail "cannot-create-run-dir" "$RUN"
STARTS=$(dirname "$0")/consecutive-starts.sh
[ -f "$STARTS" ] || fail "no-script" "$STARTS 不存在"
echo "SMOKE_S3 run_dir=$RUN timeout=$TIMEOUT"
OUT=$RUN/run.log
if ! timeout "$TIMEOUT" bash "$STARTS" >"$OUT" 2>&1; then
  rc=$?
  echo "SMOKE_S3 verdict=failed rc=$rc log=$OUT"
  tail -n 5 "$OUT" 2>/dev/null
  exit 1
fi
ok=$(grep -o 'CONSECUTIVE_STARTS ok=[0-9]/[0-9]' "$OUT" | tail -n1 || true)
[ -n "$ok" ] || fail "no-verdict-line" "日志里没有 CONSECUTIVE_STARTS 判决行（不是「通过」，是「没取到」）：$OUT"
echo "$ok"
case "$ok" in
  'CONSECUTIVE_STARTS ok=3/3') echo "SMOKE_S3 ok=1"; exit 0 ;;
  *) echo "SMOKE_S3 verdict=failed $ok log=$OUT"; exit 1 ;;
esac
