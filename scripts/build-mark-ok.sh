#!/usr/bin/env bash
# 构建成功后写成功标记：入口 jar 的闸门（scripts/build-gate.sh）只认这个标记。
#
# 什么时候写：**jar 任务成功之后**，与 staticCheck 之类同一次构建里。构建失败时绝不能写——
# 写了就等于告诉打包脚本「这次的 classes 是好的」，而事故正是这么发生的（见 build-gate.sh 的头注释）。
#
# 用法：bash scripts/build-mark-ok.sh [任务名...]
#   构建脚本在确认 gradle 退出码为 0 之后调用它，参数写进标记里的 tasks=（留个对照）。
set -euo pipefail

REPO=$(cd "$(dirname "$0")/.." && pwd)
MARKER=$REPO/build/.unimute-build-ok

mkdir -p "$REPO/build"
{
    printf 'finished=%s\n' "$(date +%s)"
    printf 'tasks=%s\n' "${*:-jar}"
    printf 'repo=%s\n' "$REPO"
} > "$MARKER"
echo "BUILD_OK marker=$MARKER finished=$(sed -n 's/^finished=//p' "$MARKER") tasks=${*:-jar}"
