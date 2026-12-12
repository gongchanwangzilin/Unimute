#!/usr/bin/env bash
# 发行件里不许出现形状档案：`semantic/shape/**` 必须是 0 条。
#
# 为什么要有这一道：`dev.unimute.semantic` 的三份 shape 档案在 `src/main` 里零运行期消费者，
# 却随发行件一起发货。发出去的资源没人读，等于发行件里多背了一份没人验证的数据；
# 而单元测试只看得见源码树，看不见打包结果——这一条只能在拿到 dist 产物之后验。
#
# 用法（产物由 scripts/entry-jar.sh 或 CI 的 loader-dist job 给出）：
#   bash scripts/check-dist-has-no-shape-assets.sh dist/unimute-boot-0.1.0.jar
#   bash scripts/check-dist-has-no-shape-assets.sh                     # 默认取 dist/unimute-boot-0.1.0.jar
#
# 退出码：0 = 0 条（通过）；1 = 有条目（失败，逐条打印）；2 = 用法错或产物不在（没跑起来，不是通过）。
set -uo pipefail

JAR=${1:-dist/unimute-boot-0.1.0.jar}

if [ ! -f "$JAR" ]; then
  printf 'usage: %s <dist-jar>\n  dist jar not found: %s\n' "$0" "$JAR" >&2
  printf '  先打包：bash scripts/entry-jar.sh %s\n' "$JAR" >&2
  exit 2
fi

count=$(unzip -l "$JAR" | grep -c 'semantic/shape' || true)
printf 'dist=%s semantic/shape entries=%s\n' "$JAR" "$count"

if [ "$count" -ne 0 ]; then
  printf 'FAIL: 形状档案不许随发行件发货，实测条目：\n' >&2
  unzip -l "$JAR" | grep 'semantic/shape' >&2
  exit 1
fi

printf 'OK: 发行件里没有任何形状档案\n'
