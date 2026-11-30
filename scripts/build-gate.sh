#!/usr/bin/env bash
# 构建成功闸：入口 jar 只许在「上一次构建真的成功」之后打。
#
# 事故（2026-11-30，主导者实测）：`unimute-build.sh ... compileJava jar staticCheck -x test` 因 SC003 失败，
# 但那个脚本即使 gradle 红了也返回 0（它 tail 输出，退出码不看 gradle），于是命令行上的 `&&` 没挡住，
# `entry-jar.sh` 照旧把 `dist/unimute-boot-0.1.0.jar` 重打了一遍，sha 从 `02c58257…` 变成 `01ff844e…`。
# 结果是 `dist/` 里躺着一只「半编译产物打进 jar」的东西——同类坑此前踩过一次（`82dd73b1…`）。
#
# 所以闸门放在打包脚本自己里，不依赖调用方：
#   1. 必须有 `build/.unimute-build-ok`（构建侧在 jar 任务成功后写，见 scripts/build-mark-ok.sh）；
#   2. 标记里必须有可读的 `finished=<epoch 秒>`；
#   3. `finished` 必须**不早于** build/classes 里最新的 .class——标记之后还有人动过字节，
#      说明这份 classes 不是标记对应的那次构建的产物。
# 三条缺任何一条都拒绝打包；拒绝时带码，并把两个时间戳原样打出来（读的人不用猜）。
#
# 用法（被 entry-jar.sh 引用，也可单独跑）：bash scripts/build-gate.sh [仓库根目录]
set -uo pipefail

# 返回 0 = 可以打包；1 = 拒绝（已打印带码原因）。
# $1 仓库根目录；$2 可选：标记文件的 Unix 秒数覆盖（用例用，生产不传）。
require_successful_build() {
    local repo=$1
    local marker="$repo/build/.unimute-build-ok"
    local classes="$repo/build/classes/java/main"
    if [ ! -f "$marker" ]; then
        echo "[BUILD_NOT_VERIFIED] 没有构建成功标记 $marker：上次构建没成功（或者根本没跑过），" >&2
        echo "[BUILD_NOT_VERIFIED] 这时 build/classes 可能停在半编译状态，dist/ 里的东西不可信，拒绝打包。" >&2
        echo "[BUILD_NOT_VERIFIED] 先成功跑一次构建（成功后由 scripts/build-mark-ok.sh 写这个标记），再来打入口 jar。" >&2
        return 1
    fi
    local finished
    finished=$(sed -n 's/^finished=//p' "$marker" | head -1)
    case "${finished:-}" in
        '' | *[!0-9]*)
            echo "[BUILD_MARKER_INVALID] $marker 里没有可读的 finished=<epoch 秒>（读到 '$finished'）：" >&2
            echo "[BUILD_MARKER_INVALID] 标记形态不对就不能当它通过了——这条闸门宁可拒，也不猜。" >&2
            return 1
            ;;
    esac
    local newest
    newest=$(find "$classes" -name '*.class' -printf '%T@\n' 2>/dev/null | sort -n | tail -1 | cut -d. -f1)
    case "${newest:-}" in
        '' | *[!0-9]*)
            echo "[BUILD_MARKER_INVALID] $classes 下找不到任何 .class：没有字节可打包，标记再新也没有意义。" >&2
            return 1
            ;;
    esac
    if [ "$newest" -gt "$finished" ]; then
        echo "[BUILD_STALE] 构建标记比最新 .class 旧：finished=$finished classes_newest=$newest"
        echo "[BUILD_STALE] 标记之后 build/classes 又被改过（重新编译过、或者上次构建半途失败留下半套字节）；" >&2
        echo "[BUILD_STALE] 这份 classes 不是标记那次成功构建的产物，拒绝打包。" >&2
        return 1
    fi
    echo "ENTRY_JAR_BUILD verdict=ok marker=$marker finished=$finished classes_newest=$newest age_s=$(( finished - newest ))"
    return 0
}

if [ "${BASH_SOURCE[0]}" = "$0" ]; then
    # 单独跑时可以用第一个参数指定仓库根（用例就是这么跑的）；不给我就按脚本位置推。
    require_successful_build "${1:-$(cd "$(dirname "$0")/.." && pwd)}" || exit 5
fi
