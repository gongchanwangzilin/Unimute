#!/usr/bin/env bash
# 隔离沙箱启动器：一条命令把真实 1.20.1 客户端拉起来，并把验收口径的证据抽出来。
#
#   atlas     日志里 `Created: <w>x<h>x<mip> minecraft:textures/atlas/*-atlas` 的条数
#   spawn     `Preparing spawn area: N%` 的行数与首尾值（客户端真在生成区块时才有）
#   ticks     tick 探针打出的 `TICKPROBE-<token> ... ticks=N`（仅 --probe）
#   exception 日志里 `Exception in thread "main"` 的条数（必须为 0）
#
# 判决三项同看（2026-11-29 主导者定）：**退出码 + stdout 判决行 + 有没有未捕获崩溃**。
# 单看退出码会把「带码拒绝」和「我们崩了」记成同一个数——`EXIT_REFUSED` 与 JVM 未捕获崩溃的默认码都是 1。
# 最后一行 `SANDBOX_VERDICT …` 是机器可读的那份：
#   RAN          退出码 0/4，日志里有 `UNIMUTE_PROGRESS step=` 行，零未捕获崩溃
#   REFUSED      日志里有 `UNIMUTE_LAUNCH_REFUSED code=<码>`
#   CRASHED      日志里有 `Exception in thread "main"`，**或**原版自己写了崩溃报告
#                （`#@!@# Game crashed!` / `crash-reports/crash-<日期>-…-client.txt`）。
#                后者是崩在渲染/服务端线程的形态：没有 main 异常，只看那条会把游戏内崩溃记成 UNKNOWN_STOP。
#                `crash_source=main|game` 标明是哪一种
#   USAGE        退出码 2（本脚本自己的用法与安全检查错误）
#   DID_NOT_RUN  一条判决行都没有 —— **没跑起来，不是被拒绝**（classpath 写错就是这个形态）
#   UNKNOWN_STOP 有进度行但没有结局行，退出码也不是 0/4
#
# 用法： bash scripts/sandbox-run.sh [选项]
#   --sandbox <dir>   沙箱根目录（默认 ~/.capy/work/mc-sandbox）
#   --timeout <秒>    子进程上限（默认 240）
#   --quickplay <世界> 进单人世界（追加 --quickPlaySingleplayer <世界>）；世界骨架用 scripts/worldgen.sh 造
#   --probe           构建并装上 tick 探针（scripts/tickprobe）
#   --log <file>      日志文件（默认 <sandbox>/out/run-<时间戳>.log）
#   --no-run          只把命令行打印出来，不启动
#   --mod-mappings <tiny>  模组字节 mojmap→intermediary 投影表（等价于 UNIMUTE_MOD_MAPPINGS）
#   --extra-jvm-arg <arg>  追加一个 JVM 参数（可重复；等价于 UNIMUTE_EXTRA_JVM_ARGS，那条按空格拆多个）
#
# 环境变量：UNIMUTE_VERSION（默认 1.20.1）、UNIMUTE_MAX_HEAP（默认 2G）、UNIMUTE_METASPACE（默认 512m）、
#           UNIMUTE_MAPPINGS（intermediary mappings.tiny 路径；不给则接缝按 MAPPINGS_ABSENT 拒绝，这是设计不是缺陷）、
#           UNIMUTE_ENTRY_JAR（外部入口 jar，等价于 --entry-jar）、
#           UNIMUTE_MOD_MAPPINGS（模组字节 mojmap→intermediary 投影表；**没有默认值、不猜路径**。不给就不传，
#           由宿主按 MOD_MAPPINGS_ABSENT 拒绝——拿别的表顶上只会让 Forge 模组的类名错位，而错位发生在运行期）、
#           UNIMUTE_EXTRA_JVM_ARGS（空格分隔的额外 JVM 参数，逐个 --jvm-arg 追加，例如
#           "-Dunimute.ui.selftest=mods"；**我们自己不拼 BootMain 命令行**，每个自证开关都走这一条）、
#           UNIMUTE_REPO_ROOT（产物所在源码树；驱动脚本与产物分处两棵树时必须给，默认本脚本所在的树）
#
# 退出码：0 正常结束 / 1 引导链拒绝 / 3 子 JVM 非零退出 / 4 超时仍在跑；2 是本脚本自己的用法与安全检查错误。
set -uo pipefail

USAGE_EXIT=2
HERE=$(cd "$(dirname "$0")" && pwd)
WORKTREE=$(cd "$HERE/.." && pwd)

SANDBOX=${HOME}/.capy/work/mc-sandbox
# 外部指定的入口 jar（也可以走同名环境变量）：指定了就不再自打。
ENTRY_JAR_OVERRIDE=${UNIMUTE_ENTRY_JAR:-}
# 模组字节的 mojmap→intermediary 投影表。没有默认值：猜一个路径等于替宿主决定用哪张表。
MOD_MAPPINGS=${UNIMUTE_MOD_MAPPINGS:-}
# 额外 JVM 参数：环境变量按空格拆，--extra-jvm-arg 可重复。默认空 ⇒ 命令行一字不变。
EXTRA_JVM_ARGS=${UNIMUTE_EXTRA_JVM_ARGS:-}
EXTRA_JVM_ARG_LIST=()
TIMEOUT=240
PROBE=0
LOG=""
RUN=1
QUICKPLAY=""
MAX_HEAP=${UNIMUTE_MAX_HEAP:-2G}
METASPACE=${UNIMUTE_METASPACE:-512m}
VERSION=${UNIMUTE_VERSION:-1.20.1}
RUN_LOCK=${HOME}/.capy/work/mc-run.lock

# 清理只登记一次。原先的写法是「先设 trap 删 $STAGE，再设 trap 删 $RUN_LOCK」：
# 后一个 trap 覆盖前一个，于是 $STAGE 从没被删过；而两个 trap 都在 $RUN_LOCK 赋值之前安装，
# 于是 --no-run 和任何前置失败都会打一行 `RUN_LOCK: unbound variable`（set -u 下引用未定义变量），
# 让「命令行核对」看起来像脚本自己坏了。锁只在**确实拿到**之后才删——否则会把别人的锁一起删掉。
STAGE=""
LOCK_OWNED=0
cleanup() {
    [ -n "$STAGE" ] && rm -rf "$STAGE"
    [ "$LOCK_OWNED" = "1" ] && rm -rf "$RUN_LOCK"
    return 0
}
trap cleanup EXIT INT TERM

while [ $# -gt 0 ]; do
    case "$1" in
        --sandbox) SANDBOX=$2; shift 2 ;;
        --timeout) TIMEOUT=$2; shift 2 ;;
        --quickplay) QUICKPLAY=$2; shift 2 ;;
        --probe) PROBE=1; shift ;;
        --log) LOG=$2; shift 2 ;;
        --entry-jar) ENTRY_JAR_OVERRIDE=$2; shift 2 ;;
        --mod-mappings) MOD_MAPPINGS=$2; shift 2 ;;
        --extra-jvm-arg) EXTRA_JVM_ARG_LIST+=("$2"); shift 2 ;;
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

# 入口 jar 的来源有两种，**外部指定优先**：
#   1. UNIMUTE_ENTRY_JAR / --entry-jar 指定一份打过并核对过的产物 —— 直接用，绝不自打。
#      自打会把调用方刚核对过的那份覆盖掉（实测：连吃四次 NoClassDefFoundError: ObjectMapper，
#      因为现场打的 classes-only jar 没有 jackson，而它顶掉了核对通过的产物）。
#   2. 没指定时现场打：classes + $SANDBOX/tools/*.jar 一起塞进去（classes-only 的 jar 缺 jackson，
#      真启动会在 SplashMods 里 NoClassDefFoundError）。
if [ -n "${ENTRY_JAR_OVERRIDE:-}" ]; then
    ENTRY_JAR=$ENTRY_JAR_OVERRIDE
    [ -f "$ENTRY_JAR" ] || fail "指定的入口 jar 不存在: $ENTRY_JAR"
    ENTRY_SOURCE=external
else
    ENTRY_JAR="$SANDBOX/unimute-boot-$$.jar"
    ENTRY_SOURCE=self-built
    STAGE=$(mktemp -d)
    cp -r "$WORKTREE/build/classes/java/main"/. "$STAGE"/ || fail "拷贝 build/classes 失败"
    for tool in "$SANDBOX"/tools/*.jar; do
        [ -f "$tool" ] || continue
        unzip -o -q "$tool" -d "$STAGE" || fail "解包 tool jar 失败: $tool"
    done
    rm -rf "$STAGE/META-INF"
    (
        cd "$STAGE" || exit 9
        "$JAVA_HOME/bin/jar" --create --file "$(cygpath -w "$ENTRY_JAR")" --date=2026-01-01T00:00:00Z . >/dev/null
    ) || fail "无法从 build/classes + tools 打出入口 jar: $ENTRY_JAR"
    rm -rf "$STAGE"
fi
echo "ENTRY_JAR source=$ENTRY_SOURCE path=$ENTRY_JAR bytes=$(stat -c %s "$ENTRY_JAR") sha256=$(sha256sum "$ENTRY_JAR" | cut -d' ' -f1)"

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

# 映射表与仓库根走 JVM 属性：接缝没有映射表就只剩官方名一条路，按 MAPPINGS_ABSENT 拒绝。
if [ -n "${UNIMUTE_MAPPINGS:-}" ]; then
    [ -f "$UNIMUTE_MAPPINGS" ] || fail "mappings 文件不存在: $UNIMUTE_MAPPINGS"
    BOOT_CMD+=(--jvm-arg "-Dunimute.mappings=$(cygpath -w "$UNIMUTE_MAPPINGS")")
fi
BOOT_CMD+=(--jvm-arg "-Dunimute.repoRoot=$(cygpath -w "${UNIMUTE_REPO_ROOT:-$WORKTREE}")")

# 模组字节的投影表：Forge 制品里的类名是 mojmap（net/minecraft/world/level/Level），宿主只定义 intermediary
# （class_*），没有这张表 Forge 模组一个都装不上。规矩同 UNIMUTE_MAPPINGS：给了就必须存在且可读，
# **启动前失败并点名**（带病启动的表现是模组内 NoClassDefFoundError，账会记到模组头上）；
# 不给就不传，由宿主按 MOD_MAPPINGS_ABSENT 拒绝，这是设计不是缺陷。
if [ -n "$MOD_MAPPINGS" ]; then
    [ -e "$MOD_MAPPINGS" ] || fail "mod mappings 文件不存在: $MOD_MAPPINGS"
    [ -f "$MOD_MAPPINGS" ] || fail "mod mappings 不是普通文件: $MOD_MAPPINGS"
    [ -r "$MOD_MAPPINGS" ] || fail "mod mappings 读不了: $MOD_MAPPINGS"
    BOOT_CMD+=(--jvm-arg "-Dunimute.modMappings=$(cygpath -w "$MOD_MAPPINGS")")
    echo "MOD_MAPPINGS path=$MOD_MAPPINGS bytes=$(stat -c %s "$MOD_MAPPINGS") sha256=$(sha256sum "$MOD_MAPPINGS" | cut -d' ' -f1)"
else
    echo "MOD_MAPPINGS absent（未传 --mod-mappings/UNIMUTE_MOD_MAPPINGS：Forge 制品的类名投影没有表，宿主将按 MOD_MAPPINGS_ABSENT 拒绝 Forge 模组）"
fi

# 额外 JVM 参数的直通道。为什么不许每次去手拼 BootMain 命令行：那等于绕开我们唯一的启动入口，
# 每加一个自证开关（如 -Dunimute.ui.selftest=mods）都要重来一次，而且手拼的那条命令不会进 recipe、
# 不会进日志，下次没人知道「这一轮到底带了哪些开关」。
#
# 格式错的三种形态一律**启动前就拒**，不许悄悄变成空的 --jvm-arg：
#   ① 引号：我们按空格拆，不实现 shell 引号；带引号的值会被原样塞进去，java 会把它当成类名的一部分；
#   ② 连续/首尾空白：那是空项，按空格拆会静默丢掉它——恰恰是「不许吞」的那种；
#   ③ 不以 - 开头的 token：java 会把第一个非 - 开头的实参当成主类名，游戏根本起不来。
if [ -n "$EXTRA_JVM_ARGS" ]; then
    case "$EXTRA_JVM_ARGS" in
        *'"'*|*"'"*) fail "[EXTRA_JVM_ARGS_INVALID] 值里带引号：$EXTRA_JVM_ARGS（按空格拆，不实现 shell 引号）" ;;
    esac
    if [[ "$EXTRA_JVM_ARGS" =~ ^[[:space:]]|[[:space:]]\$|[[:space:]][[:space:]] ]]; then
        fail "[EXTRA_JVM_ARGS_INVALID] 值里有空项（首/尾或连续空白）：$EXTRA_JVM_ARGS"
    fi
    read -r -a _extra_from_env <<< "$EXTRA_JVM_ARGS"
    EXTRA_JVM_ARG_LIST+=("${_extra_from_env[@]}")
fi
for _extra in ${EXTRA_JVM_ARG_LIST[@]+"${EXTRA_JVM_ARG_LIST[@]}"}; do
    case "$_extra" in
        -*) ;;
        *) fail "[EXTRA_JVM_ARGS_INVALID] 这一个不以 - 开头，会被 java 当成主类名：$_extra" ;;
    esac
    BOOT_CMD+=(--jvm-arg "$_extra")
done
if [ "${#EXTRA_JVM_ARG_LIST[@]}" -gt 0 ]; then
    echo "EXTRA_JVM_ARGS count=${#EXTRA_JVM_ARG_LIST[@]} args=${EXTRA_JVM_ARG_LIST[*]}"
fi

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
LOCK_OWNED=1

# 这一次是怎么起的：成功后再固化成 last-success.sh，失败时也能照着复现。
RECIPE="$LOG.recipe"
printf '%q ' "${BOOT_CMD[@]}" > "$RECIPE"
printf '\n' >> "$RECIPE"

echo "SANDBOX_RUN sandbox=$SANDBOX gameDir=$RUN_DIR version=$VERSION timeout=${TIMEOUT}s probe=$PROBE quickplay=${QUICKPLAY:-none} heap=$MAX_HEAP"
"${BOOT_CMD[@]}" > "$LOG" 2>&1
CODE=$?

# 日志语言未定：原版在中文环境下打「准备生成区域中：N%」，英文是 "Preparing spawn area: N%"。
# 中文那支必须**同时**认全角冒号与半角冒号：实测游戏在中文 locale 下打全角（U+FF1A），
# 而正则只写半角，于是 76 行单调递增的出生区进度一条都没匹配到，成功启动被判成 spawn=0——
# 与「没跑起来」长得一模一样，而那正是「引导链启动」唯一能拿出来的运行分证据。
SPAWN_RE='Preparing spawn area: *[0-9]+%|准备生成区域中[：:]? *[0-9]+%'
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
# 品牌泄漏只看**品牌文本**：客户端日志行里（`[hh:mm:ss] [线程/级别]:` 起头），去掉文件与路径之后，
# 还剩 Forge / FML / earlydisplay / KnotClient 这几个词，才算门面不是我们的。
# 实测假阳性：这条判据曾把 `mod=cloth-config-…-forge.jar` 里的 `forge` 数成泄漏，于是这个数永远是 1，
# 谁也没法用它判断「门面是不是我们的」。所以排除规则写死成两层：① 只认客户端日志行；② 先剥掉
# 制品文件名、URL、绝对路径，再在剩下的文字里数品牌词——文件名与路径不是品牌。
brand_scan=$(awk '
  {
    if ($0 !~ /^\[[0-9][0-9]:[0-9][0-9]:[0-9][0-9]\]/) next          # 只认客户端日志行
    line = $0
    gsub(/[A-Za-z0-9_.@+~\/-]*\.jar/, "", line)                    # 制品文件名
    gsub(/[a-zA-Z][a-zA-Z0-9+.-]*:\/\/[^ ]+/, "", line)             # URL
    gsub(/[A-Za-z]:[\\\/][^ ]+/, "", line)                          # Windows 绝对路径
    gsub(/\/[A-Za-z0-9_.@+~\/-]{2,}/, "", line)                      # 仓内/沙箱路径
    if (tolower(line) ~ /(forge|fml|earlydisplay|knotclient)/) {
      hits++
      print "brand_leaks_line=" substr($0, 1, 200)
    }
  }
  END { printf "count=%d\n", hits + 0 }
' "$LOG")
brand=$(printf '%s\n' "$brand_scan" | sed -n 's/^count=//p')
printf '%s\n' "$brand_scan" | grep -v '^count=' >&2

# 三项同看，缺一项就把「崩了」和「拒绝了」混成一个数。
refusal_code=$(grep -a -o -m1 -E 'UNIMUTE_LAUNCH_REFUSED code=[A-Z_]+' "$LOG" | cut -d= -f2)
failure_code=$(grep -a -o -m1 -E 'UNIMUTE_PROGRESS outcome=failure-page code=[A-Z_]+' "$LOG" | cut -d= -f2)
progress_steps=$(grep -a -c 'UNIMUTE_PROGRESS' "$LOG")
# 阶段推进行单独数一份：不是每个 UNIMUTE_PROGRESS 行都带 step=（mod=、mods=、outcome= 都不带），
# 拿 step= 的行数当「走了几步」会把一条已经走完的引导链数成 1 步。
step_lines=$(grep -a -c -E 'UNIMUTE_PROGRESS step=[A-Z_]+' "$LOG")
# 「跑起来过」的正数自证：进度行、atlas、出生区，任一项非零就说明 JVM 真的进到过我们的引导链里。
run_evidence=$((progress_steps + atlas + spawn_lines))
child_exit=$(grep -a -o -m1 -E 'CHILD_EXIT -?[0-9]+' "$LOG" | cut -d' ' -f2)
# 游戏自己崩的证据：原版崩在渲染/服务端线程时**没有** `Exception in thread "main"`，
# 只留下 `#@!@# Game crashed!` 与 `crash-reports/crash-<日期>-…-client.txt`。
# 我们自己的失败页写的是 `crash-reports/unimute-boot-…`，所以这里只认原版那一组，不重叠。
game_crash=$(grep -a -c -E '#@!@# Game crashed!|crash-reports/crash-[0-9]{4}-[0-9]{2}-' "$LOG")
if [ "$crashes" -gt 0 ]; then
    # 未捕获崩溃优先：有它就是崩了，无论退出码几。
    VERDICT=CRASHED
    crash_source=main
elif [ "$game_crash" -gt 0 ]; then
    VERDICT=CRASHED
    crash_source=game
elif [ -n "${refusal_code:-}" ]; then
    VERDICT=REFUSED
elif [ "${CODE:-1}" = "2" ]; then
    VERDICT=USAGE
elif [ "$run_evidence" -gt 0 ]; then
    case "${CODE:-1}" in
        0 | 4) VERDICT=RAN ;;
        *) VERDICT=UNKNOWN_STOP ;;
    esac
else
    # 一条进度行、一条 atlas、一条出生区都没有：不是被拒绝，是我们根本没把它跑起来。
    VERDICT=DID_NOT_RUN
fi

echo "=== evidence ==="
echo "log:          $LOG"
echo "verdict:      $VERDICT   (退出码 + 判决行 + 未捕获崩溃 三项同看；DID_NOT_RUN = 没跑起来，不是被拒绝)"
echo "exit:         $CODE   child_exit=${child_exit:-none}   progress_steps=$progress_steps (step= 行 $step_lines)"
echo "refusal:      ${refusal_code:-none}   failure_page: ${failure_code:-none}"
echo "atlas:        $atlas"
echo "spawn area:   $spawn_lines lines  first=${spawn_first:-none} last=${spawn_last:-none}"
echo "tick lines:   $tick_lines   first=${tick_first:-none} last=${tick_last:-none}"
echo "main loop:    $lag_lines line(s) matching \"Can't keep up | 后运行了\"（主循环判据）"
echo "brand leaks:  $brand   (Forge/FML/earlydisplay/KnotClient, 必须为 0)"
echo 'main exceptions: '"$crashes"
echo "SANDBOX_VERDICT verdict=$VERDICT crash_source=${crash_source:-none} exit=$CODE child_exit=${child_exit:-none} progress_steps=$progress_steps main_exceptions=$crashes refusal=${refusal_code:-none} atlas=$atlas spawn=$spawn_lines tick_lines=$tick_lines brand_leaks=$brand"

# `last-success.sh` 这个名字只配给 RAN：退出码 0/4 但一条进度行都没有的启动不是成功，照着它复现只会复现一次没跑起来。
if [ "$VERDICT" = "RAN" ]; then
    {
        echo "#!/usr/bin/env bash"
        echo "# 最后一次拉起来的完整命令（$(date -Is)）。重跑它得到同一条启动路径。"
        cat "$RECIPE"
    } > "$SANDBOX/out/last-success.sh"
    chmod +x "$SANDBOX/out/last-success.sh" 2>/dev/null
    echo "last success: $SANDBOX/out/last-success.sh"
fi

exit "$CODE"
