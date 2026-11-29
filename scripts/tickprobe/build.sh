#!/usr/bin/env bash
# 构建沙箱 tick 探针（scripts/tickprobe）。
#
# 探针只在隔离沙箱 ~/.capy/work/mc-sandbox 里用：它不是产品代码，不进 build/libs，
# 也不碰 D:/Minecraft/meta/**（只读引用那里的 Forge API jar）。
#
# 用法： bash scripts/tickprobe/build.sh [输出目录]
#   JAVA_HOME             指定 javac 所在的 JDK（默认取 meta 里的运行时）
#   UNIMUTE_FORGE_LIBS    libraries 根（默认 /d/Minecraft/meta/libraries）
#   UNIMUTE_FORGE_VERSION Forge 版本目录名（默认 1.20.1-47.4.28）
set -euo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
JAVA_HOME=${JAVA_HOME:-/d/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d}
LIBS=${UNIMUTE_FORGE_LIBS:-/d/Minecraft/meta/libraries}
FORGE_VERSION=${UNIMUTE_FORGE_VERSION:-1.20.1-47.4.28}
OUT=${1:-$HERE/out}

EVENTBUS=$(ls -d "$LIBS"/net/minecraftforge/eventbus/*/eventbus-*.jar | sort -V | tail -1)
WLIBS=$(cygpath -w "$LIBS")
CP="$WLIBS/net/minecraftforge/forge/$FORGE_VERSION/forge-$FORGE_VERSION-universal.jar"
CP="$CP;$(cygpath -w "$EVENTBUS")"
CP="$CP;$WLIBS/net/minecraftforge/javafmllanguage/$FORGE_VERSION/javafmllanguage-$FORGE_VERSION.jar"

rm -rf "$OUT"
mkdir -p "$OUT/classes/META-INF"
cp "$HERE/mods.toml" "$OUT/classes/META-INF/mods.toml"

"$JAVA_HOME/bin/javac" -encoding UTF-8 --release 17 -Xlint:all -Werror \
    -cp "$CP" \
    -d "$(cygpath -w "$OUT/classes")" \
    "$(cygpath -w "$HERE")/src/dev/unimute/probe/TickProbe.java"

(cd "$OUT/classes" && "$JAVA_HOME/bin/jar" --create --file "$(cygpath -w "$OUT/unimute-tickprobe.jar")" \
    --date=2026-01-01T00:00:00Z .)

echo "built: $OUT/unimute-tickprobe.jar"
echo "sha256: $(sha256sum "$OUT/unimute-tickprobe.jar" | cut -d' ' -f1)"
echo "size:   $(stat -c %s "$OUT/unimute-tickprobe.jar") bytes"
