#!/usr/bin/env bash
# 干跑校验交付的别名 json：合出命令行、逐条列缺口。全程不启动游戏，不弹窗口。
#
# 用法：alias-audit.sh [--dry-run] [--quickplay-singleplayer <存档>]
set -uo pipefail

SANDBOX=${SANDBOX:-$HOME/.capy/work/mc-sandbox}
ALIAS=${ALIAS:-$SANDBOX/pcl2/versions/1.20.1-unimute/1.20.1-unimute.json}
PARENT=${PARENT:-$SANDBOX/meta/versions/1.20.1/1.20.1.json}
PARENT_JAR=${PARENT_JAR:-$SANDBOX/meta/versions/1.20.1/1.20.1.jar}
JAVA_HOME=${JAVA_HOME:-/d/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d}

HERE=$(cd "$(dirname "$0")" && pwd)
. "$HERE/lib/platform.sh"
# java 可执行名与 classpath 分隔符都不是写死的东西：`bin/java.exe` 在 Linux 上找不到，
# 写死的 ';' 在 Linux 上会把整条 classpath 拼成一个不存在的路径（报出来是「jar 不存在」）。
JAVA=$(unimute_java) || exit 2
cd "$HERE/.." || exit 1
CP_ENTRIES=("$(unimute_native_path build/classes/java/main)")
for jar in "$SANDBOX"/tools/jackson-*.jar; do
    [ -f "$jar" ] && CP_ENTRIES+=("$(unimute_native_path "$jar")")
done
CP=$(unimute_cp "${CP_ENTRIES[@]}")

"$JAVA" -cp "$CP" dev.unimute.boot.launcher.AliasAudit \
    "$(unimute_native_path "$ALIAS")" "$(unimute_native_path "$PARENT")" "$(unimute_native_path "$PARENT_JAR")" \
    "$(unimute_native_path "$SANDBOX/meta/libraries")" "$(unimute_native_path "$SANDBOX/pcl2/libraries")" "$@"
