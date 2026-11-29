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

cd "$(dirname "$0")/.." || exit 1
CP="$(cygpath -w build/classes/java/main);$(for jar in "$SANDBOX"/tools/jackson-*.jar; do cygpath -w "$jar"; done | tr '\n' ';')"

"$JAVA_HOME/bin/java.exe" -cp "$CP" dev.unimute.boot.launcher.AliasAudit \
    "$(cygpath -w "$ALIAS")" "$(cygpath -w "$PARENT")" "$(cygpath -w "$PARENT_JAR")" \
    "$(cygpath -w "$SANDBOX/meta/libraries")" "$(cygpath -w "$SANDBOX/pcl2/libraries")" "$@"
