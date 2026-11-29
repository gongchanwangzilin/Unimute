#!/usr/bin/env bash
# 打印运行时真正会用到的几个库 jar 的绝对路径（jackson ×3 + **全部** org.ow2.asm 构件），
# 来源是 Gradle 自己解析出的版本，不在脚本里写死版本号、也不从缓存目录里随手挑一个——
# 那两件事都出过事（启动侧拿到 9.7.1 而构建是 9.11.1，于是加载器在一个与模组毫无关系的位置崩在「读不了 class 文件」）。
#
# asm 的构件**不写清单**：注入路径上加了 Analyzer/SimpleVerifier 之后，runtimeClasspath 上会多出
# asm-tree / asm-analysis，将来还可能多别的。写死一份清单就会漏，而漏了的表现是启动时
# NoClassDefFoundError——看起来像「注入坏了」，不是「少一个 jar」。所以这里问 Gradle 要全量。
#
# 用法：bash scripts/runtime-libs.sh [worktree 目录]
# 输出：每行 `module:version<TAB>jar 绝对路径`
set -uo pipefail

TREE=${1:-$(cd "$(dirname "$0")/.." && pwd)}
CACHE=${GRADLE_CACHE:-$HOME/.gradle/caches/modules-2/files-2.1}
JAVA_HOME=${JAVA_HOME:-/d/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d}

resolved=$(cd "$TREE" && JAVA_HOME="$JAVA_HOME" GRADLE_OPTS="-Xmx1200m" \
    ./gradlew -q dependencies --configuration runtimeClasspath 2>/dev/null)

emit() {
    local module=$1 version=$2 group name jar
    group=${module%%:*}
    name=${module##*:}
    # Gradle 缓存里 group 目录保留点号（com.fasterxml.jackson.core/…），不转成斜杠
    jar=$(find "$CACHE/$group/$name/$version" -name "$name-$version.jar" 2>/dev/null | head -1)
    if [ -z "$jar" ]; then
        echo "$module:$version 已解析，但缓存里找不到 jar" >&2
        exit 1
    fi
    printf '%s:%s\t%s\n' "$module" "$version" "$jar"
}

for module in "com.fasterxml.jackson.core:jackson-databind" \
              "com.fasterxml.jackson.core:jackson-core" \
              "com.fasterxml.jackson.core:jackson-annotations"; do
    version=$(echo "$resolved" | grep -o "$module:[0-9][0-9.]*" | head -1 | cut -d: -f3)
    if [ -z "$version" ]; then
        echo "解析不到 $module 的版本（Gradle 输出里没有这一行）" >&2
        exit 1
    fi
    emit "$module" "$version"
done

asm=$(echo "$resolved" | grep -o 'org\.ow2\.asm:[a-z-]*:[0-9][0-9.]*' | sort -u)
if [ -z "$asm" ]; then
    echo "解析不到任何 org.ow2.asm 构件（Gradle 输出里没有 asm 行）" >&2
    exit 1
fi
while IFS= read -r line; do
    [ -n "$line" ] || continue
    emit "${line%:*}" "${line##*:}"
done <<< "$asm"
