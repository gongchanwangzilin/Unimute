#!/usr/bin/env bash
# 在隔离沙箱里造一个 1.20.1 世界骨架（只留 level.dat），供客户端 --quickPlaySingleplayer 进世界用。
#
# 为什么只留 level.dat：验收口径的 tick 证据是客户端日志里 `Preparing spawn area: N%` 单调上升，
# 那串百分比只有在客户端<b>真的在生成区块</b>时才出现。预先烘焙好区块的世界会一秒过完，只剩一行 100%，
# 那不是主循环证据。所以这里只借专用服务器写出 level.dat（种子、版本、数据包配置），区块全部丢弃。
#
# 做法是客户端 jar 自带的 net.minecraft.server.Main（1.20.1 的 client jar 里就有这个类），
# classpath 直接用 BootMain classpath 打出来的那一串——同一个 meta、同一套库，不另拼一份。
#
# 用法： bash scripts/worldgen.sh [--sandbox <dir>] [--world <名字>] [--restage]
#   --restage  不重跑服务器，只把已有的 worldgen/gen/level.dat 重新搬进 run/saves/<名字>
#              （区块全丢，客户端每次都要自己生成 —— 三连启稳定性测试每轮都得是同一份起点）
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
WORKTREE=$(cd "$HERE/.." && pwd)
SANDBOX=${HOME}/.capy/work/mc-sandbox
WORLD=unimute-probe
VERSION=${UNIMUTE_VERSION:-1.20.1}
RESTAGE=0

while [ $# -gt 0 ]; do
    case "$1" in
        --sandbox) SANDBOX=$2; shift 2 ;;
        --world) WORLD=$2; shift 2 ;;
        --restage) RESTAGE=1; shift ;;
        *) echo "unknown option: $1" >&2; exit 2 ;;
    esac
done

JAVA_HOME=${JAVA_HOME:-/d/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d}
JAVA="$JAVA_HOME/bin/java"
META="$SANDBOX/meta"
GEN="$SANDBOX/worldgen"

[ -x "$JAVA" ] || { echo "WORLDGEN_ERROR: 没有 java: $JAVA" >&2; exit 2; }
[ -d "$WORKTREE/build/classes/java/main" ] || { echo "WORLDGEN_ERROR: 先构建: bash ~/.capy/work/unimute-build.sh $WORKTREE" >&2; exit 2; }

# classpath 的分隔符与路径形态跟着**主机**走（同 scripts/sandbox-run.sh 的同一段）：
# Windows 用 ';' 且 java.exe 只认 cygpath -w 的形态；Linux/macOS 用 ':'，cygpath 是恒等垫片。
case "$(uname -s)" in
    MINGW*|MSYS*|CYGWIN*) CLASSPATH_SEP=';' ;;
    *) CLASSPATH_SEP=':' ;;
esac

classpath() {
    local joined="" entry
    for entry in "$@"; do
        joined="$joined${joined:+$CLASSPATH_SEP}$(cygpath -w "$entry")"
    done
    printf '%s' "$joined"
}

TOOL_JAR_LIST=()
for jar in "$SANDBOX"/tools/*.jar; do
    [ -f "$jar" ] && TOOL_JAR_LIST+=("$jar")
done
# 没有 tool jar 时不能"照跑"：BootMain 读版本 json 要 jackson，缺了它报的是
# 「classpath 取不到」，而真因是沙箱没装工具 jar——两种结论的处置完全不同。
[ "${#TOOL_JAR_LIST[@]}" -gt 0 ] || { echo "WORLDGEN_ERROR: 沙箱 tools/ 下缺 tool jar（jackson/asm）：$SANDBOX/tools" >&2; exit 2; }

TOOLCP="$(classpath "$WORKTREE/build/classes/java/main" ${TOOL_JAR_LIST[@]+"${TOOL_JAR_LIST[@]}"})"

# `--java` 同理（见 scripts/sandbox-run.sh 的同一段理由）：干净 runner 上没有 `<meta>/java_versions`。
CP=$("$JAVA" -cp "$TOOLCP" dev.unimute.boot.BootMain classpath --meta "$(cygpath -w "$META")" --game-dir "$(cygpath -w "$SANDBOX/run")" --java "$(cygpath -w "$JAVA")" --version "$VERSION") || {
        echo "WORLDGEN_ERROR: 取 classpath 失败" >&2; exit 3; }

# **客户端 jar 自己接上去**：启动 classpath 里故意没有它（游戏类只由宿主加载器从文件里打开），
# 而 `net.minecraft.server.Main` 就在这只 jar 里。少了它，专用服务器报的是
# `ClassNotFoundException: net.minecraft.server.Main`——离真因（我们自己没把它接上）隔了一层。
CLIENT_JAR="$META/versions/$VERSION/$VERSION.jar"
[ -f "$CLIENT_JAR" ] || { echo "WORLDGEN_ERROR: 没有客户端 jar：$CLIENT_JAR" >&2; exit 2; }
CP="$CP$CLASSPATH_SEP$(cygpath -w "$CLIENT_JAR")"
echo "WORLDGEN_CLASSPATH entries=$(printf '%s' "$CP" | awk -v sep="$CLASSPATH_SEP" '{print split($0, a, sep)}') client_jar=$CLIENT_JAR"

rm -rf "$GEN"
mkdir -p "$GEN"
printf 'eula=true\n' > "$GEN/eula.txt"

# 专用服务器写完 level.dat 就会接受 stdin 的 stop；区块不保留，所以停在哪一步都不影响结果。
# 必须在 GEN 里起：server.properties 与 eula.txt 都是按当前工作目录找的，不是按 --universe。
(
    cd "$GEN" || exit 9
    printf 'stop\n' | "$JAVA" -Xmx1G -XX:MaxMetaspaceSize=384m -cp "$CP" net.minecraft.server.Main \
        --nogui --universe . --world gen --port 25585 > server.log 2>&1
)
SERVER_EXIT=$?

LEVEL="$GEN/gen/level.dat"
if [ ! -f "$LEVEL" ]; then
    echo "WORLDGEN_ERROR: 服务器没有写出 level.dat（退出码 $SERVER_EXIT），见 $GEN/server.log" >&2
    tail -5 "$GEN/server.log" >&2
    exit 3
fi

# 只搬 level.dat：区块、poi、entities 全部留在 worldgen 里不进客户端世界。
DEST="$SANDBOX/run/saves/$WORLD"
rm -rf "$DEST"
mkdir -p "$DEST"
cp "$LEVEL" "$DEST/level.dat"

echo "WORLDGEN ok world=$WORLD level_dat=$DEST/level.dat bytes=$(stat -c %s "$DEST/level.dat")"
echo "WORLDGEN server_exit=$SERVER_EXIT server_log=$GEN/server.log"
grep -a -m1 "Preparing spawn area" "$GEN/server.log" >/dev/null 2>&1 \
    && echo "WORLDGEN note: 服务器侧也打过 Preparing spawn area（客户端会自己重新生成，不共用这些区块）"
