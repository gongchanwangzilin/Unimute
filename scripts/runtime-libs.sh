#!/usr/bin/env bash
# 打印运行时真正会用到的**全部**库 jar（坐标 + 绝对路径），来源是 Gradle 自己解析出的 runtimeClasspath。
#
# 为什么是「全部」而不是一份白名单：这里是**入口 jar 的打包集合**。以前这份清单只要 jackson 与 asm，
# 于是 `net/fabricmc/tiny-remapper` 与 `net/fabricmc/mapping-io` 从来没被打进去——发行件在
# `GameClassRemap.apply` 上 `NoClassDefFoundError: net/fabricmc/tinyremapper/TinyRemapper`。
# 白名单的形态决定了「新加一个依赖」必然漏，而漏了要到玩家机器上才暴露；所以集合由 Gradle 的解析结果决定，
# 不在这里手写坐标、也不从缓存目录里随手挑一个（那两件事都出过事：启动侧拿到 9.7.1 而构建是 9.11.1）。
#
# 用法：bash scripts/runtime-libs.sh [worktree 目录]
# 输出：每行 `group:artifact:version<TAB>jar 绝对路径`
set -uo pipefail

TREE=${1:-$(cd "$(dirname "$0")/.." && pwd)}
JAVA_HOME=${JAVA_HOME:-/d/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d}
INIT="$TREE/scripts/runtime-classpath.gradle"

[ -f "$INIT" ] || { echo "缺少解析用的初始化脚本：$INIT" >&2; exit 1; }

resolved=$(cd "$TREE" && JAVA_HOME="$JAVA_HOME" GRADLE_OPTS="-Xmx1200m" \
    ./gradlew -q -I "$INIT" printRuntimeClasspath 2>/dev/null)
status=$?
if [ "$status" -ne 0 ] || [ -z "${resolved// /}" ]; then
    echo "解析运行时 classpath 失败（gradlew 退出 $status，没有输出）。入口 jar 的打包集合不能靠猜。" >&2
    exit 1
fi

# 每行的 jar 必须真的在盘上：坐标解析出来而文件不存在，打包那一步会「解开一个空文件」。
count=0
while IFS=$'\t' read -r coordinate jar; do
    [ -n "${coordinate:-}" ] || continue
    if [ ! -f "${jar:-}" ]; then
        echo "解析到 $coordinate，但文件不存在：${jar:-<空>}" >&2
        exit 1
    fi
    count=$((count + 1))
done <<< "$resolved"

if [ "$count" -eq 0 ]; then
    echo "运行时 classpath 解析出 0 个 jar：这不是「没有依赖」，是我们没解析到（不许据此打一个空壳）" >&2
    exit 1
fi

# 这三件是发行件的硬要求，缺一件就在游戏里变成 NoClassDefFoundError。缺了明说，别等到玩家那里。
for required in net.fabricmc:tiny-remapper net.fabricmc:mapping-io org.ow2.asm:asm; do
    if ! printf '%s\n' "$resolved" | cut -f1 | grep -q "^${required}:"; then
        echo "运行时 classpath 里没有 $required（发行件会在启动时 NoClassDefFoundError）" >&2
        exit 1
    fi
done

printf '%s\n' "$resolved"
