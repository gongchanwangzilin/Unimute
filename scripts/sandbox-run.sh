#!/usr/bin/env bash
# 隔离沙箱启动器：一条命令把真实 1.20.1 客户端拉起来，并把验收口径的证据抽出来。
#
#   atlas     日志里 `Created: <w>x<h>x<mip> minecraft:textures/atlas/*-atlas` 的条数
#   spawn     `Preparing spawn area: N%` 的行数与首尾值（客户端真在生成区块时才有）
#   ticks     tick 探针打出的 `TICKPROBE-<token> ... ticks=N`（仅 --probe）
#   exception 日志里 `Exception in thread "main"` 的条数（必须为 0）
#
# 用法： bash scripts/sandbox-run.sh [选项]
#   --sandbox <dir>   沙箱根目录（默认 ~/.capy/work/mc-sandbox）
#   --timeout <秒>    子进程上限（默认 240）
#   --quickplay <世界> 进单人世界（追加 --quickPlaySingleplayer <世界>）；世界骨架用 scripts/worldgen.sh 造
#   --probe           构建并装上 tick 探针（scripts/tickprobe）
#   --log <file>      日志文件（默认 <sandbox>/out/run-<时间戳>.log）
#   --no-run          只把命令行打印出来，不启动
#
# 环境变量：UNIMUTE_VERSION（默认 1.20.1）、UNIMUTE_MAX_HEAP（默认 2G）、UNIMUTE_METASPACE（默认 512m）
#
# 退出码：0 正常结束 / 1 引导链拒绝 / 3 子 JVM 非零退出 / 4 超时仍在跑；2 是本脚本自己的用法与安全检查错误。
set -uo pipefail

USAGE_EXIT=2
HERE=$(cd "$(dirname "$0")" && pwd)
WORKTREE=$(cd "$HERE/.." && pwd)

SANDBOX=${HOME}/.capy/work/mc-sandbox
TIMEOUT=240
PROBE=0
LOG=""
RUN=1
QUICKPLAY=""
MAX_HEAP=${UNIMUTE_MAX_HEAP:-2G}
METASPACE=${UNIMUTE_METASPACE:-512m}
VERSION=${UNIMUTE_VERSION:-1.20.1}

while [ $# -gt 0 ]; do
    case "$1" in
        --sandbox) SANDBOX=$2; shift 2 ;;
        --timeout) TIMEOUT=$2; shift 2 ;;
        --quickplay) QUICKPLAY=$2; shift 2 ;;
        --probe) PROBE=1; shift ;;
        --log) LOG=$2; shift 2 ;;
        --no-run) RUN=0; shift ;;
        -h|--help) sed -n '2,20p' "$0"; exit 0 ;;
        *) echo "unknown option: $1" >&2; exit $USAGE_EXIT ;;
    esac
done

JAVA_HOME=${JAVA_HOME:-/d/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d}
JAVA="$JAVA_HOME/bin/java"
META="$SANDBOX/meta"
RUN_DIR="$SANDBOX/run"

fail() { echo "SANDBOX_ERROR: $*" >&2; exit $USAGE_EXIT; }

[ -x "$JAVA" ] || fail "找不到 java 运行时: $JAVA"
[ -d "$META/versions" ] || fail "沙箱没有 meta/versions: $META"
[ -d "$RUN_DIR" ] || fail "沙箱没有 run/（gameDir 必须预先存在，不由脚本代建）: $RUN_DIR"
[ -d "$WORKTREE/build/classes/java/main" ] || fail "还没构建：先跑 bash ~/.capy/work/unimute-build.sh $WORKTREE"

# gameDir 必须在沙箱内：任何一次启动测试都不许落到用户的 .minecraft 上。
REAL_SANDBOX=$(realpath "$SANDBOX")
REAL_RUN=$(realpath "$RUN_DIR")
case "$REAL_RUN" in
    "$REAL_SANDBOX"/*) : ;;
    *) fail "gameDir 不在沙箱内: $REAL_RUN（沙箱 $REAL_SANDBOX）" ;;
esac

TOOL_JARS=""
for jar in "$SANDBOX"/tools/*.jar; do
    [ -f "$jar" ] && TOOL_JARS="$TOOL_JARS$(cygpath -w "$jar");"
done
[ -n "$TOOL_JARS" ] || fail "沙箱 tools/ 下缺 tool jar（jackson）：$SANDBOX/tools"

# 入口 jar 与产品代码同源：每次用 build/classes 现场打包（check 任务不产 jar）。
# 文件名带 pid：上一轮被强杀的子进程可能还占着旧 jar，换名会被 Windows 拒绝，换个名字最省事。
ENTRY_JAR="$SANDBOX/unimute-boot-$$.jar"
rm -f "$SANDBOX"/unimute-boot-*.jar 2>/dev/null
(
    cd "$WORKTREE/build/classes/java/main" || exit 9
    "$JAVA_HOME/bin/jar" --create --file "$(cygpath -w "$ENTRY_JAR")" --date=2026-01-01T00:00:00Z . >/dev/null
) || fail "无法从 build/classes/java/main 打出入口 jar: $ENTRY_JAR"

if [ "$PROBE" = "1" ]; then
    bash "$HERE/tickprobe/build.sh" "$SANDBOX/tickprobe" >/dev/null || fail "tick 探针构建失败"
    mkdir -p "$RUN_DIR/mods"
    cp "$SANDBOX/tickprobe/unimute-tickprobe.jar" "$RUN_DIR/mods/" || fail "无法把探针放进 run/mods"
fi

if [ -z "$LOG" ]; then
    LOG="$SANDBOX/out/run-$(date +%Y%m%d-%H%M%S).log"
fi

TOOLCP="$(cygpath -w "$WORKTREE")\\build\\classes\\java\\main;$TOOL_JARS"
BOOT_CMD=("$JAVA" -cp "$TOOLCP" dev.unimute.boot.BootMain run
    --meta "$(cygpath -w "$META")" --game-dir "$(cygpath -w "$RUN_DIR")"
    --entry dev.unimute.boot.UnimuteEntry --entry-jar "$(cygpath -w "$ENTRY_JAR")"
    --timeout "$TIMEOUT" --max-heap "$MAX_HEAP" --metaspace "$METASPACE" --version "$VERSION")

if [ -n "${UNIMUTE_SPLASH_DUMP:-}" ]; then
    mkdir -p "$UNIMUTE_SPLASH_DUMP"
    BOOT_CMD+=(--jvm-arg "-Dunimute.splash.dump=$(cygpath -w "$UNIMUTE_SPLASH_DUMP")")
fi

if [ -n "$QUICKPLAY" ]; then
    [ -f "$RUN_DIR/saves/$QUICKPLAY/level.dat" ] || fail "世界不存在: $RUN_DIR/saves/$QUICKPLAY/level.dat（先跑 scripts/worldgen.sh）"
    BOOT_CMD+=(--game-arg --quickPlaySingleplayer --game-arg "$QUICKPLAY")
fi

if [ "$RUN" = "0" ]; then
    printf '%q ' "${BOOT_CMD[@]}"; echo
    exit 0
fi

# 同机同时只跑一个启动测试（跨线程共用的锁）。僵死判据：超过 30 分钟，或锁里没有属主。
RUN_LOCK=${HOME}/.capy/work/mc-run.lock
STALE=$((30 * 60))

take_run_lock() {
    mkdir "$RUN_LOCK" 2>/dev/null || return 1
    printf 'pid=%s start=%s wt=%s log=%s\n' "$$" "$(date -Is)" "$WORKTREE" "$LOG" > "$RUN_LOCK/owner"
    return 0
}

if ! take_run_lock; then
    age=0
    [ -f "$RUN_LOCK/owner" ] && age=$(( $(date +%s) - $(stat -c %Y "$RUN_LOCK/owner" 2>/dev/null || echo 0) ))
    if [ ! -f "$RUN_LOCK/owner" ] || [ "$age" -gt "$STALE" ]; then
        echo "note: clearing stale run lock (${age}s, owner=$(cat "$RUN_LOCK/owner" 2>/dev/null || echo none))" >&2
        rm -rf "$RUN_LOCK"
    fi
    take_run_lock || fail "别人正在跑启动测试: $(cat "$RUN_LOCK/owner" 2>/dev/null)"
fi
trap 'rm -rf "$RUN_LOCK"' EXIT INT TERM

# 这一次是怎么起的：成功后再固化成 last-success.sh，失败时也能照着复现。
RECIPE="$LOG.recipe"
printf '%q ' "${BOOT_CMD[@]}" > "$RECIPE"
printf '\n' >> "$RECIPE"

echo "SANDBOX_RUN sandbox=$SANDBOX gameDir=$RUN_DIR version=$VERSION timeout=${TIMEOUT}s probe=$PROBE quickplay=${QUICKPLAY:-none} heap=$MAX_HEAP"
"${BOOT_CMD[@]}" > "$LOG" 2>&1
CODE=$?

# 日志语言未定：原版在中文环境下打「准备生成区域中: N%」，英文是 "Preparing spawn area: N%"。
SPAWN_RE='Preparing spawn area: [0-9]+%|准备生成区域中:? *[0-9]+%'
LAG_RE="Can't keep up|无法跟上|后运行了"
atlas=$(grep -a -c -E "Created: [0-9]+x[0-9]+x[0-9]+ minecraft:textures/atlas/" "$LOG")
spawn_lines=$(grep -a -c -E "$SPAWN_RE" "$LOG")
spawn_first=$(grep -a -o -E "$SPAWN_RE" "$LOG" | head -1)
spawn_last=$(grep -a -o -E "$SPAWN_RE" "$LOG" | tail -1)
lag_lines=$(grep -a -c -E "$LAG_RE" "$LOG")
tick_first=$(grep -a -o -E "ticks=[0-9]+" "$LOG" | head -1 | cut -d= -f2)
tick_last=$(grep -a -o -E "ticks=[0-9]+" "$LOG" | tail -1 | cut -d= -f2)
tick_lines=$(grep -a -c "TICKPROBE" "$LOG")
crashes=$(grep -a -c 'Exception in thread "main"' "$LOG")
# 只查游戏进程自己输出的行：脚本回显的 RUN_COMMAND 里本来就有 unimute 字样，不能算泄漏。
brand=$(grep -a -v -E "^(RUN_COMMAND|SANDBOX_|UNIMUTE_|CHILD_EXIT|spawn area:|tick lines:|brand leaks:)" "$LOG"     | grep -a -c -iE "forge|fml|earlydisplay|knotclient")

case "$CODE" in
    0) OUTCOME=exited ;;
    1) OUTCOME=refused ;;
    3) OUTCOME=child_failed ;;
    4) OUTCOME=still_running ;;
    *) OUTCOME=unknown ;;
esac

echo "=== evidence ==="
echo "log:          $LOG"
echo "exit:         $CODE ($OUTCOME)"
echo "atlas:        $atlas"
echo "spawn area:   $spawn_lines lines  first=${spawn_first:-none} last=${spawn_last:-none}"
echo "tick lines:   $tick_lines   first=${tick_first:-none} last=${tick_last:-none}"
echo "main loop:    $lag_lines line(s) matching \"Can't keep up | 后运行了\"（主循环判据）"
echo "brand leaks:  $brand   (Forge/FML/earlydisplay/KnotClient, 必须为 0)"
echo 'main exceptions: '"$crashes"

if [ "$CODE" = "0" ] || [ "$CODE" = "4" ]; then
    {
        echo "#!/usr/bin/env bash"
        echo "# 最后一次拉起来的完整命令（$(date -Is)）。重跑它得到同一条启动路径。"
        cat "$RECIPE"
    } > "$SANDBOX/out/last-success.sh"
    chmod +x "$SANDBOX/out/last-success.sh" 2>/dev/null
    echo "last success: $SANDBOX/out/last-success.sh"
fi

exit "$CODE"
