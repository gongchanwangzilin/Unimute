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
# 默认用 L6 自己从版本 json 生成的那份（126 条现存 / 24 条是别的平台的 natives）。
# 共享的 libraries-1.20.1.txt 被并发重写过（一度只剩一行自引用），默认不再指向它。
LIBS=${LIBS:-C:/Users/Administrator/.capy/work/host-jar/libraries-1.20.1.l6.txt}
# 首选 --version-json：加载器自己从版本 json 解析库清单并排除 natives，完全不经过共享清单文件。
# 共享清单这类中间产物被并发重写过（~/.capy/work/host-jar/libraries-1.20.1.txt 一度变成自引用），能不用就不用。
# --version-json 目前还没把库清单喂进来（实测 parsed=0 listed=0），所以默认关闭；
# L5 修好后设 VERSION_JSON=1 再启用。
VERSION_JSON=${VERSION_JSON:-}
MOD=${MOD:-}
JAVA_HOME=${JAVA_HOME:-/d/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d}
GRADLE_CACHE=${GRADLE_CACHE:-C:/Users/Administrator/.gradle/caches/modules-2/files-2.1}

CP="$(cygpath -w "$TREE/build/classes/java/main")"
for pattern in "com.fasterxml.jackson.core/jackson-databind/*/*/jackson-databind-*.jar" \
               "com.fasterxml.jackson.core/jackson-core/*/*/jackson-core-*.jar" \
               "com.fasterxml.jackson.core/jackson-annotations/*/*/jackson-annotations-*.jar" \
               "org.ow2.asm/asm/*/*/asm-*.jar"; do
    jar=$(ls $GRADLE_CACHE/$pattern 2>/dev/null | tail -1)
    [ -n "$jar" ] && CP="$CP;$(cygpath -w "$jar")"
done

if [ "${VERSION_JSON:-0}" = "1" ]; then
    VERSION_JSON=D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.json
    args=(--run --mappings "$(cygpath -w "$MAPPINGS")" --version-json "$(cygpath -w "$VERSION_JSON")" "$HOST_JAR")
else
    args=(--run --mappings "$(cygpath -w "$MAPPINGS")" --libraries "$(cygpath -w "$LIBS")" "$HOST_JAR")
fi
[ -n "$MOD" ] && args+=("$(cygpath -w "$MOD")")

echo "TREE     : $TREE"
echo "HOST_JAR : $HOST_JAR"
echo "库来源   : $([ "${VERSION_JSON:-0}" = "1" ] && echo "版本 json" || echo "L6 清单 $LIBS")"
echo "MOD      : ${MOD:-（零模组；用法判据会拒成 exit=2）}"
echo "COMMAND  : $JAVA_HOME/bin/java.exe -Dunimute.repoRoot=$TREE -cp <classes;jackson;asm> dev.unimute.host.LoaderMain ${args[*]}"

if [ "${RUN:-0}" != "1" ]; then
    echo "（只打印命令；加 RUN=1 才真跑。这条路不开窗。）"
    exit 0
fi

"$JAVA_HOME/bin/java.exe" -Dstdout.encoding=UTF-8 -Dunimute.repoRoot="$(cygpath -w "$TREE")" \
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
