#!/usr/bin/env bash
# 品牌泄漏尺子：只量**品牌面**，不量内容里的字样。
#
# 用法：bash scripts/brand-leaks.sh <日志>
# 输出（机器可读，一行）：
#   BRAND_LEAKS count=<命中数> surface=<检查了多少行品牌面> tokens=forge:a,fml:b,earlydisplay:c,knotclient:d
#   BRAND_LEAK_LINE …（每条命中一行，最多 20 条）
#   BRAND_LEAKS_NOTE reason=no-brand-surface-lines   ← surface=0 时出现：此时的 0 不是证据
#
# 为什么必须改口径（实测 create-selftest.log，树 ebcde6f3e）：
# 旧的量法是「客户端日志行里出现 Forge/FML/earlydisplay/KnotClient 就算泄漏」，于是我们**诚实交代**的东西
# 全被记成泄漏，`brand_leaks=1499`：
#   abandoned create（FORGE）… Forge 事件订阅者的分派…      ← 我们台账里的格式名与说明
#   entrypoint=dev.engine_room.flywheel.impl.FlywheelForge#<init>()V   ← 模组自己的类名
# 这两类都不是品牌面。数字被自己的诚实推高之后，「我们没在冒充 Forge」这条唯一的证据就作废了——
# **继续红着，下次真泄漏出现时没人会信这个数。**
#
# 所以判据改成量「面」：
#   1. 先按「这一行是谁打的」分流：只有我们自己的品牌面前缀行才算（见 BRAND_PREFIXES）；
#      报表行、游戏与模组自己的行一律不进来。模组类名因此天然不在分母里；
#   2. 进到品牌面之后，再按形态剥掉 `XxxForge#member` 这类模组入口点写法——那是名字，不是门面；
#   3. surface=0 时明说「这一轮没有品牌面行可查」，不拿 0 冒充证据。
#
# 品牌面的三处（任何一处出现别的加载器的名字，都说明门面不是我们的）：
#   UNIMUTE_TITLE   窗口标题（玩家抬眼就看见的那一行）
#   UNIMUTE_UI      我们注入的资源包名/描述（加载屏那张图与它的名字）
#   UNIMUTE_FAILURE 失败页文案（崩了的时候玩家看到的唯一一屏）
set -uo pipefail

# 两种调用形态（sandbox-run.sh 只要数字，人看的时候要明细）：
#   bash scripts/brand-leaks.sh <日志>            全部输出
#   bash scripts/brand-leaks.sh --count <日志>    只打命中数（一行一个整数）
#   bash scripts/brand-leaks.sh --surface <日志>  只打品牌面行数（一行一个整数）
# 分开成子命令，是为了让取数这件事不依赖调用方手里的 sed 反引用——那种写法第一次就写错过
# （取数时 sed 的反引用曾经被写成控制字符，取到的数是空，而空数与 0 长得一模一样）。
MODE=all
case "${1:-}" in
    --count) MODE=count; shift ;;
    --surface) MODE=surface; shift ;;
esac
LOG=${1:-}
[ -n "$LOG" ] || { echo "usage: bash scripts/brand-leaks.sh <log>" >&2; exit 2; }
[ -f "$LOG" ] || { echo "BRAND_LEAKS count=0 surface=0 tokens=forge:0,fml:0,earlydisplay:0,knotclient:0"
                   echo "BRAND_LEAKS_NOTE reason=log-absent path=$LOG"; exit 0; }

report=$(LC_ALL=C awk '
BEGIN {
  n = split("UNIMUTE_TITLE UNIMUTE_UI UNIMUTE_FAILURE", prefixes, " ")
}
{
  surface = 0
  for (i = 1; i <= n; i++) {
    if (index($0, prefixes[i] " ") == 1 || index($0, prefixes[i] ":") == 1) { surface = 1; break }
  }
  if (!surface) next
  surface_lines++

  line = $0
  # 模组入口点/类名形态：FlywheelForge#<init>、net.createmod.ponder.ForgePonder#<init>()
  gsub(/[A-Za-z0-9_.$]*Forge[A-Za-z0-9_.$]*#/, "", line)
  gsub(/[A-Za-z0-9_.$]*Forge[A-Za-z0-9_.$]*\(/, "", line)
  # **FQN 不是品牌面**：`net/minecraftforge/...`、`net/neoforged/...`、`net/fabricmc/...` 这些是包名，
  # 出现在我们自己的拒绝证据行里（「拒绝必须给证据」那条义务）与模组的反射名里，与「谁在当门面」无关。
  # 不剥掉它们，`brand_leaks` 会被我们**越诚实**的证据推得越高——那正是这个尺子最初要消灭的东西。
  # 斜杠形式（JVM 内部名）与点号形式（源码/日志里的 FQN）两种都要剥。
  gsub(/net\/(minecraftforge|neoforged|fabricmc)\/[A-Za-z0-9_$/.]*/, "", line)
  gsub(/net\.(minecraftforge|neoforged|fabricmc)\.[A-Za-z0-9_$.]*/, "", line)
  low = tolower(line)

  hit = 0
  if (low ~ /forge/) { forge++; hit = 1 }
  if (low ~ /(^|[^a-z0-9])fml([^a-z0-9]|$)/) { fml++; hit = 1 }
  if (low ~ /earlydisplay/) { earlydisplay++; hit = 1 }
  if (low ~ /knotclient/) { knotclient++; hit = 1 }

  if (hit) {
    hits++
    if (hits <= 20) print "BRAND_LEAK_LINE " substr($0, 1, 200)
  }
}
END {
  printf "BRAND_LEAKS count=%d surface=%d tokens=forge:%d,fml:%d,earlydisplay:%d,knotclient:%d\n",
         hits + 0, surface_lines + 0, forge + 0, fml + 0, earlydisplay + 0, knotclient + 0
  if (surface_lines + 0 == 0) print "BRAND_LEAKS_NOTE reason=no-brand-surface-lines"
}
' "$LOG")

# 取数用 awk 按字段取，不用 sed 反引用：这里第一次写就成了控制字符，取到的空值与 0 长得一样。
# 而且必须只输出一行——多出来的一行 NOTE 会让调用方的整数比较炸成 "integer expression expected"。
count_value=$(printf '%s
' "$report" | awk '/^BRAND_LEAKS count=/ { split($0, f, "count="); split(f[2], g, " "); print g[1]; exit }')
surface_value=$(printf '%s
' "$report" | awk '/^BRAND_LEAKS / { for (i = 1; i <= NF; i++) if ($i ~ /^surface=/) { sub(/^surface=/, "", $i); print $i; exit } }')
case "$MODE" in
    count) echo "${count_value:-0}" ;;
    surface) echo "${surface_value:-0}" ;;
    *) printf '%s
' "$report" ;;
esac
