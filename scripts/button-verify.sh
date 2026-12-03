#!/usr/bin/env bash
# 按钮这条线的可复跑检查：在一个给定的树上跑 LoaderMain --run，把注入台账原样打出来。
#
# 这条路**不开窗**（host/** 里没有任何调用客户端 main 的地方），所以它验的是
# 「注入有没有落到 class_442#method_25426()V 上」，不是画面。画面要等接缝 launch(...) 落地。
#
# 用法：
#   TREE=<worktree 目录> bash scripts/button-verify.sh            # 只打印命令
#   TREE=<worktree 目录> RUN=1 bash scripts/button-verify.sh      # 真跑（仍不开窗）
#   TREE=… MOD=~/.capy/work/probe-mod/jar/unimute-probe-1.0.0.jar RUN=1 bash scripts/button-verify.sh
set -uo pipefail

TREE=${TREE:?用法: TREE=<worktree 目录> [RUN=1] [MOD=<jar>] bash scripts/button-verify.sh}
HOST_JAR=${HOST_JAR:-D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.jar}
MAPPINGS=${MAPPINGS:-C:/Users/Administrator/.capy/work/l34-target/interm-map/mappings/mappings.tiny}
# 默认走 --version-json：加载器自己按版本 json 解析库，不读也不写共享清单文件。
# 共享清单 ~/.capy/work/host-jar/libraries-1.20.1.txt 被并发写坏过（一度只剩一行自引用），
# 而它是加载器的**产物**（只给 L3 的索引构建读），不是我们的输入——所以别拿它当参数。
# 实测：declared=141 resolved=99，injection-class-table 从 7423 涨到 35760。
VERSION_JSON=${VERSION_JSON:-1}
# 后备：--libraries 吃的是**目录或 jar**，不是一行一个路径的清单文件
# （把 .txt 当参数传进去会被当 jar 打开，报 LIBRARY_JAR_UNUSABLE / ZipException）。
LIBS=${LIBS:-D:/Minecraft/meta/libraries}
MOD=${MOD:-}
JAVA_HOME=${JAVA_HOME:-/d/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d}
GRADLE_CACHE=${GRADLE_CACHE:-C:/Users/Administrator/.gradle/caches/modules-2/files-2.1}

HERE=$(cd "$(dirname "$0")" && pwd)
. "$HERE/lib/platform.sh"
JAVA=$(unimute_java) || exit 2
CP="$(unimute_native_path "$TREE/build/classes/java/main")"
# 库一律取 Gradle 解析出的版本（scripts/runtime-libs.sh），不在脚本里写死版本号、
# 也不从缓存里随手挑——启动侧拿到 9.7.1 而构建是 9.11.1 时，崩点会落在与模组无关的地方。
while IFS=$'	' read -r coordinate jar; do
    [ -n "${jar:-}" ] && CP="$CP$(unimute_cp_sep)$(unimute_native_path "$jar")"
done < <(bash "$(dirname "$0")/runtime-libs.sh" "$TREE")

if [ "${VERSION_JSON:-1}" = "1" ]; then
    VERSION_JSON_PATH=${VERSION_JSON_PATH:-D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.json}
    args=(--run --mappings "$(unimute_native_path "$MAPPINGS")" --version-json "$(unimute_native_path "$VERSION_JSON_PATH")" "$(unimute_native_path "$HOST_JAR")")
else
    args=(--run --mappings "$(unimute_native_path "$MAPPINGS")" --libraries "$(unimute_native_path "$LIBS")" "$(unimute_native_path "$HOST_JAR")")
fi
[ -n "$MOD" ] && args+=("$(unimute_native_path "$MOD")")

echo "TREE     : $TREE"
echo "HOST_JAR : $HOST_JAR"
echo "库来源   : $([ "${VERSION_JSON:-1}" = "1" ] && echo "版本 json ${VERSION_JSON_PATH:-}" || echo "目录 $LIBS")"
echo "MOD      : ${MOD:-（零模组；用法判据会拒成 exit=2）}"
echo "COMMAND  : $JAVA -Dunimute.repoRoot=$TREE -cp <classes$(unimute_cp_sep)jackson$(unimute_cp_sep)asm> dev.unimute.host.LoaderMain ${args[*]}"

if [ "${RUN:-0}" != "1" ]; then
    echo "（只打印命令；加 RUN=1 才真跑。这条路不开窗。）"
    exit 0
fi

"$JAVA" -Dstdout.encoding=UTF-8 -Dunimute.repoRoot="$(unimute_native_path "$TREE")" \
    -cp "$CP" dev.unimute.host.LoaderMain "${args[@]}" > /tmp/button-verify.out 2>&1
code=$?

echo "=== 判决行"; head -1 /tmp/button-verify.out
echo "=== injection 全部行"; grep -a "injection" /tmp/button-verify.out || echo "（无 injection 行）"
echo "=== 按钮日志行"; grep -a "unimute ui button" /tmp/button-verify.out || echo "（无）"
echo "=== 拒绝行"; grep -a "^refusal\|^tally" /tmp/button-verify.out | head -4
echo "=== 崩溃"; grep -a -c 'Exception in thread "main"' /tmp/button-verify.out
echo "exit=$code"
[ "$code" -eq 4 ] && exit 4
exit "$code"
