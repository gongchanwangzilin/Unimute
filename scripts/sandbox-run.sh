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
#
# 归因顺序（判据只在 scripts/lib/verdict.sh 一处，本脚本不自己判）：
#   ① 先找 stdout 判决行：`PASS` / `REFUSED` / `refusal <类别>/<码> clause=… subject=… detail=…`
#      （以及引导链在进加载器之前的 `UNIMUTE_LAUNCH_REFUSED code=<码>`）。找到就按判决行归因。
#   ② 找不到判决行：记「没跑起来」（DID_NOT_RUN），并把**命令行、退出码、stderr 首行原样**打出来。
#      这一档绝不许记成「被拒绝」——退出码 1 在「按条款拒绝」与「JVM 未捕获崩溃」之间是同一个数。
#   ③ 有未捕获崩溃（`Exception in thread "main"`，或原版崩溃报告）且没有拒绝判决行 → CRASHED：
#      它同样是「没有判决」，只是原因已知；崩溃的结论不许写成拒绝。
#
# 退出码语义（加载器侧，LoaderMain / BootMain 共用）：
#   0 计划（放行未执行）/ 正常结束；1 按条款拒绝；2 参数错；3 加载器自身崩溃；4 超时仍在跑；5 无判决。
# 本脚本自己的退出码沿用被启动那一次：0 正常结束 / 1 引导链拒绝 / 3 子 JVM 非零退出 / 4 超时仍在跑，
# 2 是本脚本自己的用法与安全检查错误。
# 最后一行 `SANDBOX_VERDICT …` 是机器可读的那份：
#   RAN          退出码 0/4，日志里有 `UNIMUTE_PROGRESS step=` 行，零未捕获崩溃
#   REFUSED      日志里有拒绝判决行：`REFUSED` / `refusal <类别>/<码> …` / `UNIMUTE_LAUNCH_REFUSED code=<码>`
#   CRASHED      日志里有 `Exception in thread "main"`，**或**原版自己写了崩溃报告
#                （`#@!@# Game crashed!` / `crash-reports/crash-<日期>-…-client.txt`）。
#                后者是崩在渲染/服务端线程的形态：没有 main 异常，只看那条会把游戏内崩溃记成 UNKNOWN_STOP。
#                `crash_source=main|game` 标明是哪一种
#   USAGE        退出码 2（本脚本自己的用法与安全检查错误）
#   DID_NOT_RUN  一条判决行都没有 —— **没跑起来，不是被拒绝**（classpath 写错就是这个形态）
#   TIMED_OUT    到了 --timeout，子进程还在跑，被我们的脚本强制结束（`BootMain` 的 exit 4）。
#                **这一档不是通过**：它只说明「还活着」，不说明引导链走完了、也不说明它没崩——
#                一个卡在加载屏等关窗的进程与一个正在生成区块的进程，在这一档里长得一模一样。
#                旧的写法把 0 与 4 都记成 RAN，于是「脚本超时」被算成「跑起来了」。
#   NO_DECISION  子进程非零退出且一条判决行都没有（`BootMain` 的 exit 5）——「没判决」不是「被拒绝」
#   UNKNOWN_STOP 有进度行但结局与上面几档都对不上
#
# 用法： bash scripts/sandbox-run.sh [选项]
#   --sandbox <dir>   沙箱根目录（默认 ~/.capy/work/mc-sandbox）
#   --timeout <秒>    子进程上限（默认 240）
#   --quickplay <世界> 进单人世界（追加 --quickPlaySingleplayer <世界>）；世界骨架用 scripts/worldgen.sh 造
#   --probe           构建并装上 tick 探针（scripts/tickprobe）
#   --log <file>      日志文件（默认 <sandbox>/out/run-<时间戳>.log）
#   --no-run          只把命令行打印出来，不启动
#   --entry-jar <jar> 要验的那只入口 jar（等价于 UNIMUTE_ENTRY_JAR）。**不给就失败**（ENTRY_JAR_UNSPECIFIED）：
#                     出厂那只带 12 个 bundled 真库，现场自打那只不带，拿后者验出来的结论不能代表发布物。
#   --self-build-entry-jar
#                     明确要求「拿 build/classes + tools 现打一只」——只有想单独验源码树时才用；
#                     每次都会打出 ENTRY_JAR source=self-built 那一行（path/bytes/sha256 齐全）。
#   --mod-mappings <tiny>  模组字节 mojmap→intermediary 投影表，**可重复**（多张表按路径分隔符拼成一个值）
#   --extra-jvm-arg <arg>  追加一个 JVM 参数（可重复；等价于 UNIMUTE_EXTRA_JVM_ARGS，那条按空格拆多个）
#   --game-arg <arg>       追加一个**透传给游戏**的参数（可重复、按给定顺序追加到命令行尾部）。
#                          玩家的 `--strict` 就走这里：它是入口自己的开关，不是我们的、也不是启动器的，
#                          于是除 `--game-arg` 之外没有任何地方能把它送到 `UnimuteEntry`（第九轮实测：
#                          直接写 `--strict` 会被本脚本当未知选项退出 2，只能先 `--no-run` 再手改 argv）。
#
# 环境变量：UNIMUTE_VERSION（默认 1.20.1）、UNIMUTE_MAX_HEAP（默认 2G）、UNIMUTE_METASPACE（默认 512m）、
#           UNIMUTE_MAPPINGS（intermediary mappings.tiny 路径；不给则接缝按 MAPPINGS_ABSENT 拒绝，这是设计不是缺陷）、
#           UNIMUTE_ENTRY_JAR（外部入口 jar，等价于 --entry-jar）、
#           UNIMUTE_MOD_MAPPINGS（模组字节 mojmap→intermediary 投影表，可给多张、按路径分隔符分隔
#           （Windows `;`、其它 `:`）；**没有默认值、不猜路径**。不给就不传，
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
# 外部指定的入口 jar（也可以走同名环境变量）。**没有默认值**：不给就失败。
ENTRY_JAR_OVERRIDE=${UNIMUTE_ENTRY_JAR:-}
# 现打入口 jar 是**显式**选项，不是缺省：自打那只的装配路径（build/classes + tools）与出厂那只不同，
# 用它验出来的结论不能代表发布物——实测代价：ponder/flywheel 报「缺少类型
# com.electronwill.nightconfig.core.UnmodifiableConfig」，而那个类只存在于出厂那只（dist/…，带 12 个 bundled
# 真库），薄 jar 里 0 个。整轮验收因此验的是一只不会出厂的 jar。
SELF_BUILD_ENTRY_JAR=0
# 模组字节的 mojmap→intermediary 投影表。没有默认值：猜一个路径等于替宿主决定用哪张表。
# 它是**多张**：mojmap→intermediary 与 srg→intermediary 是两张不同的表，宿主按路径分隔符切开逐个用。
# 实测脚枪：脚本原来只留最后一个 --mod-mappings，于是产品只拿到一张表，Create 的四件制品全体入口点
# NoClassDefFoundError: net/minecraft/...（官方名）——错的是我们的命令行，报错却指向模组。
MOD_MAPPINGS_LIST=()
# classpath 的分隔符跟着**主机**走，不跟着「脚本是在哪个平台上写的」走：
# Windows 的 java.exe 用 ';'，Linux/macOS 用 ':'。写死 ';' 的后果是 Linux 上整条 classpath
# 被当成一个路径，报出来是「classpath 里的 jar 不存在」——而真因是脚本只认一个平台。
# 判据只活在 scripts/lib/platform.sh 一处：六份脚本各写一遍，就会有六份漂法。
. "$HERE/lib/platform.sh"
# 判决归因（退出码 / 判决行 / 未捕获崩溃 三项同看）也只在这一处，本脚本不自己判。
. "$HERE/lib/verdict.sh"
CLASSPATH_SEP=$(unimute_cp_sep)
MOD_MAPPINGS_SEP=$CLASSPATH_SEP
if [ -n "${UNIMUTE_MOD_MAPPINGS:-}" ]; then
    IFS="$MOD_MAPPINGS_SEP" read -r -a _mm_from_env <<< "${UNIMUTE_MOD_MAPPINGS}"
    MOD_MAPPINGS_LIST+=("${_mm_from_env[@]}")
fi
# 额外 JVM 参数：环境变量按空格拆，--extra-jvm-arg 可重复。默认空 ⇒ 命令行一字不变。
EXTRA_JVM_ARGS=${UNIMUTE_EXTRA_JVM_ARGS:-}
EXTRA_JVM_ARG_LIST=()
# 透传给游戏的参数（`--game-arg`，可重复、按给定顺序）：玩家的 `--strict` 走这里。
GAME_ARG_LIST=()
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
        --self-build-entry-jar) SELF_BUILD_ENTRY_JAR=1; shift ;;
        --mod-mappings) MOD_MAPPINGS_LIST+=("$2"); shift 2 ;;
        --extra-jvm-arg) EXTRA_JVM_ARG_LIST+=("$2"); shift 2 ;;
        --game-arg) GAME_ARG_LIST+=("$2"); shift 2 ;;
        --no-run) RUN=0; shift ;;
        -h|--help) sed -n '2,69p' "$0"; exit 0 ;;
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

# 若干路径 → 一条 classpath。每个条目都过 `cygpath -w`：Windows 上换成 java.exe 认的形态，
# 其它平台上 scripts/linux/cygpath-shim.sh 恒等返回，于是同一份脚本两个平台都能跑。
classpath() {
    local native=() entry
    for entry in "$@"; do native+=("$(unimute_native_path "$entry")"); done
    unimute_cp "${native[@]}"
}

TOOL_JAR_LIST=()
for jar in "$SANDBOX"/tools/*.jar; do
    [ -f "$jar" ] && TOOL_JAR_LIST+=("$jar")
done
[ "${#TOOL_JAR_LIST[@]}" -gt 0 ] || fail "沙箱 tools/ 下缺 tool jar（jackson）：$SANDBOX/tools"

# 入口 jar 必须**显式**指明来源，脚本不再替调用方猜：
#   1. UNIMUTE_ENTRY_JAR / --entry-jar 指定一份打过并核对过的产物 —— 这就是要验的发布物。
#   2. --self-build-entry-jar 要求现场打：classes + $SANDBOX/tools/*.jar 一起塞进去
#      （classes-only 的 jar 缺 jackson，真启动会在 SplashMods 里 NoClassDefFoundError）。
#   3. 两个都没给 → [ENTRY_JAR_UNSPECIFIED] 失败。
# 为什么不再默认自打：产品走 A（dist 胖 jar，带 12 个 bundled 真库）、验收走 B（脚本现打薄 jar），
# 两边都在、都绿，但**验的不是要发的东西**——ponder/flywheel 那条「缺少类型 UnmodifiableConfig」
# 就是这么来的：那个类在出厂那只里，在现打这只里一个都没有。
if [ -n "${ENTRY_JAR_OVERRIDE:-}" ] && [ "$SELF_BUILD_ENTRY_JAR" = "1" ]; then
    fail "[ENTRY_JAR_CONFLICT] 同时给了 --entry-jar/UNIMUTE_ENTRY_JAR 与 --self-build-entry-jar：要验哪一只说清楚，别让脚本替你选"
fi
if [ -n "${ENTRY_JAR_OVERRIDE:-}" ]; then
    ENTRY_JAR=$ENTRY_JAR_OVERRIDE
    [ -f "$ENTRY_JAR" ] || fail "指定的入口 jar 不存在: $ENTRY_JAR"
    ENTRY_SOURCE=external
elif [ "$SELF_BUILD_ENTRY_JAR" = "1" ]; then
    ENTRY_JAR="$SANDBOX/unimute-boot-$$.jar"
    ENTRY_SOURCE=self-built
    echo "ENTRY_JAR_WARN source=self-built 这是现场打的那只（build/classes + tools），装配路径与出厂 dist/ 不同，结论不代表发布物" >&2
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
else
    fail "[ENTRY_JAR_UNSPECIFIED] 没给 --entry-jar / UNIMUTE_ENTRY_JAR：要验的是出厂那只入口 jar（带 bundled 库）；现场自打那只（build/classes + tools）的装配路径与发布物不同，拿它验出来的结论不代表发布物。要验发布物就 --entry-jar <dist/unimute-boot-*.jar>，确实要打源码树那只再加 --self-build-entry-jar。"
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
# 目录自己建：干净 runner 上 `<sandbox>/out` 不一定存在，而重定向失败会让一次启动变成"没跑起来"。
mkdir -p "$(dirname "$LOG")"

TOOLCP="$(classpath "$WORKTREE/build/classes/java/main" ${TOOL_JAR_LIST[@]+"${TOOL_JAR_LIST[@]}"})"
# `--java` 是**显式**的：不给的话 BootMain 会去 `<meta>/java_versions` 找版本 json 声明的那套运行时，
# 而干净 runner 上那份目录根本不存在（`JAVA_RUNTIME_MISSING`）。这里钉住的是本脚本自己用的那个 java，
# 并且打一行说清楚钉的是谁——两种来源不许在日志里长得一样。
echo "SANDBOX_JAVA java=$JAVA source=JAVA_HOME"
BOOT_CMD=("$JAVA" -cp "$TOOLCP" dev.unimute.boot.BootMain run
    --meta "$(cygpath -w "$META")" --game-dir "$(cygpath -w "$RUN_DIR")"
    --java "$(cygpath -w "$JAVA")"
    --entry dev.unimute.boot.UnimuteEntry --entry-jar "$(cygpath -w "$ENTRY_JAR")"
    --timeout "$TIMEOUT" --max-heap "$MAX_HEAP" --metaspace "$METASPACE" --version "$VERSION"
    ${GAME_ARG_LIST[@]+"${GAME_ARG_LIST[@]}"})
# 映射表与仓库根走 JVM 属性：接缝没有映射表就只剩官方名一条路，按 MAPPINGS_ABSENT 拒绝。
if [ -n "${UNIMUTE_MAPPINGS:-}" ]; then
    [ -f "$UNIMUTE_MAPPINGS" ] || fail "mappings 文件不存在: $UNIMUTE_MAPPINGS"
    BOOT_CMD+=(--jvm-arg "-Dunimute.mappings=$(cygpath -w "$UNIMUTE_MAPPINGS")")
fi
BOOT_CMD+=(--jvm-arg "-Dunimute.repoRoot=$(cygpath -w "${UNIMUTE_REPO_ROOT:-$WORKTREE}")")

# 游戏参数追加在**最后**：`--jvm-arg` 那些是 BootMain 自己的选项，玩家的 `--strict` 要排在它们之后，
# 才是「游戏的参数」。可重复、按给定顺序。
# 每一件都成对追加：`--game-arg <值>` 是 `BootMain` 自己的选项形态（`--quickplay` 那条也是这么写的），
# 裸着追加会被当成多余的定位参数。
for _game_arg in ${GAME_ARG_LIST[@]+"${GAME_ARG_LIST[@]}"}; do
    BOOT_CMD+=(--game-arg "$_game_arg")
done

# 模组字节的投影表：Forge 制品里的类名是 mojmap（net/minecraft/world/level/Level），宿主只定义 intermediary
# （class_*），没有这张表 Forge 模组一个都装不上。规矩同 UNIMUTE_MAPPINGS：给了就必须存在且可读，
# **启动前失败并点名**（带病启动的表现是模组内 NoClassDefFoundError，账会记到模组头上）；
# 不给就不传，由宿主按 MOD_MAPPINGS_ABSENT 拒绝，这是设计不是缺陷。
if [ "${#MOD_MAPPINGS_LIST[@]}" -gt 0 ]; then
    # 逐张校验、逐张自证：只校验拼好的那一串，等于「缺一张也过得去」，而缺一张正是今晚的故障形态。
    mod_mappings_joined=""
    mod_mappings_index=0
    for mod_mappings_table in "${MOD_MAPPINGS_LIST[@]}"; do
        mod_mappings_index=$((mod_mappings_index + 1))
        [ -n "$mod_mappings_table" ] || fail "[MOD_MAPPINGS_INVALID] 第 $mod_mappings_index 张表是空值（分隔符连写或首尾多余）"
        [ -e "$mod_mappings_table" ] || fail "[MOD_MAPPINGS_INVALID] 第 $mod_mappings_index 张表不存在: $mod_mappings_table"
        [ -f "$mod_mappings_table" ] || fail "[MOD_MAPPINGS_INVALID] 第 $mod_mappings_index 张表不是普通文件: $mod_mappings_table"
        [ -r "$mod_mappings_table" ] || fail "[MOD_MAPPINGS_INVALID] 第 $mod_mappings_index 张表读不了: $mod_mappings_table"
        echo "MOD_MAPPINGS table=$mod_mappings_index path=$mod_mappings_table bytes=$(stat -c %s "$mod_mappings_table") sha256=$(sha256sum "$mod_mappings_table" | cut -d' ' -f1)"
        mod_mappings_joined="$mod_mappings_joined$( [ -n "$mod_mappings_joined" ] && printf '%s' "$MOD_MAPPINGS_SEP" )$(cygpath -w "$mod_mappings_table")"
    done
    BOOT_CMD+=(--jvm-arg "-Dunimute.modMappings=$mod_mappings_joined")
    echo "MOD_MAPPINGS tables=$mod_mappings_index joined=$mod_mappings_joined"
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
# 锁所在的那一层目录先建出来：干净 runner 上没有 `~/.capy/work`，于是 `mkdir "$RUN_LOCK"`
# 会因父目录不存在而失败，而失败又被读成「别人正在跑」——一条不存在的锁把启动挡在门外。
mkdir -p "$(dirname "$RUN_LOCK")"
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
    take_run_lock || fail "别人正在跑启动测试（锁 $RUN_LOCK，属主 $(cat "$RUN_LOCK/owner" 2>/dev/null || echo 读不到)）；同机同时只允许一个启动测试"
fi
LOCK_OWNED=1

# 这一次是怎么起的：成功后再固化成 last-success.sh，失败时也能照着复现。
RECIPE="$LOG.recipe"
printf '%q ' "${BOOT_CMD[@]}" > "$RECIPE"
printf '\n' >> "$RECIPE"

echo "SANDBOX_RUN sandbox=$SANDBOX gameDir=$RUN_DIR version=$VERSION timeout=${TIMEOUT}s probe=$PROBE quickplay=${QUICKPLAY:-none} heap=$MAX_HEAP game_args=${#GAME_ARG_LIST[@]}"
# 出生区推进的**速率**只有配着这段墙钟才有意义：绝对点数取决于这台机器这段时间有多挤，
# 而判据脚本要把它当证据打出来（同一份代码实测 300 秒涨 40 点、600 秒涨 17 点）。
LAUNCH_STARTED=$(date +%s)
# 两条流分开收：单列 stderr 不是要和日志分家，是为了让「stderr 首行」有定义——
# 「没跑起来」那一档必须把命令行、退出码、stderr 首行原样摆出来，否则 13 件 exit=1 零判决行
# 的分布与「13 件全部被拒」在纸上一模一样（实测踩过）。收完再把 stderr 逐行加前缀并进日志，
# 证据一条不丢，只是标明它来自哪条流。
STDERR_LOG="$LOG.stderr"
"${BOOT_CMD[@]}" > "$LOG" 2> "$STDERR_LOG"
CODE=$?
elapsed=$(( $(date +%s) - LAUNCH_STARTED ))
if [ -s "$STDERR_LOG" ]; then
    sed 's/^/[STDERR] /' "$STDERR_LOG" >> "$LOG"
fi

# 日志语言未定：原版在中文环境下打「准备生成区域中：N%」，英文是 "Preparing spawn area: N%"。
# 中文那支必须**同时**认全角冒号与半角冒号：实测游戏在中文 locale 下打全角（U+FF1A），
# 而正则只写半角，于是 76 行单调递增的出生区进度一条都没匹配到，成功启动被判成 spawn=0——
# 与「没跑起来」长得一模一样，而那正是「引导链启动」唯一能拿出来的运行分证据。
# 判据正则都在 scripts/lib/verdict.sh（UNIMUTE_SPAWN_RE / UNIMUTE_ATLAS_RE / UNIMUTE_LAG_RE），
# 本脚本不再各留一份：同一件事写两处，两处迟早给出不同结论。
atlas=$(unimute_atlas_lines "$LOG")
spawn_lines=$(unimute_spawn_lines "$LOG")
spawn_first=$(grep -a -o -E "$UNIMUTE_SPAWN_RE" "$LOG" | head -1)
spawn_last=$(grep -a -o -E "$UNIMUTE_SPAWN_RE" "$LOG" | tail -1)
lag_lines=$(unimute_lag_lines "$LOG")
tick_first=$(grep -a -o -E "ticks=[0-9]+" "$LOG" | head -1 | cut -d= -f2)
tick_last=$(grep -a -o -E "ticks=[0-9]+" "$LOG" | tail -1 | cut -d= -f2)
tick_lines=$(unimute_tick_lines "$LOG")
crashes=$(unimute_main_exceptions "$LOG")
# 品牌泄漏只看**品牌面**：窗口标题（UNIMUTE_TITLE）、我们注入的资源包（UNIMUTE_UI）、失败页文案
# （UNIMUTE_FAILURE）。报表行（`abandoned create（FORGE）…`）、模组类名（`FlywheelForge#<init>`）、
# 游戏与模组自己的行一律不进来——旧口径把这几类都数成泄漏，于是我们越诚实交代这个数越大
# （实测 create-selftest.log 是 1499，而品牌面里一条都没有）。尺子本身在 scripts/brand-leaks.sh，
# 那边有正反两条用例；这里只取它的两个数。
brand=$(bash "$HERE/brand-leaks.sh" --count "$LOG")
brand_surface=$(bash "$HERE/brand-leaks.sh" --surface "$LOG")
bash "$HERE/brand-leaks.sh" "$LOG" | grep -E '^(BRAND_LEAK_LINE|BRAND_LEAKS_NOTE) ' >&2 || true
# surface=0 时那个 0 不是证据：这一轮没有任何品牌面行可查（例如根本没走到设标题那一步）。
brand_note=""
if [ "${brand_surface:-0}" -eq 0 ]; then
    brand_note="   （本次没有品牌面可查：surface=0，这个 0 不算证据）"
fi

# 三项同看（判决行优先、退出码作佐证、崩溃单独成档），判据只在 scripts/lib/verdict.sh 一处。
refusal_code=$(unimute_refusal_code "$LOG")
failure_code=$(grep -a -o -m1 -E 'UNIMUTE_PROGRESS outcome=failure-page code=[A-Z_]+' "$LOG" | cut -d= -f2)
progress_steps=$(unimute_progress_steps "$LOG")
# 阶段推进行单独数一份：不是每个 UNIMUTE_PROGRESS 行都带 step=（mod=、mods=、outcome= 都不带），
# 拿 step= 的行数当「走了几步」会把一条已经走完的引导链数成 1 步。
step_lines=$(unimute_step_lines "$LOG")
# 「跑起来过」的正数自证：进度行、atlas、出生区，任一项非零就说明 JVM 真的进到过我们的引导链里。
run_evidence=$(unimute_run_evidence "$LOG")
child_exit=$(grep -a -o -m1 -E 'CHILD_EXIT -?[0-9]+' "$LOG" | cut -d' ' -f2)
# 谁结束了这一次：`deadline` = 我们的脚本到点杀了子进程（EXIT_TIMEOUT=4），`child-exit` = 子进程自己退出。
# 这两者在报表上必须分开：契约里「跑起来了」要求的是后者，前者只证明它还活着。
case "${CODE:-1}" in
    4) stop_reason=deadline ;;
    *) stop_reason=child-exit ;;
esac
# 游戏自己崩的证据也数一份，只用于打印：归因已经在放置判决的那个函数里做完。
game_crash=$(unimute_game_crash_lines "$LOG")
VERDICT_FIELDS=$(unimute_verdict "$LOG" "${CODE:-1}")
verdict_field() { printf '%s\n' "$VERDICT_FIELDS" | tr ' ' '\n' | sed -n "s/^$1=//p"; }
VERDICT=$(verdict_field verdict)
judgement=$(verdict_field judgement)
crash_source=$(verdict_field crash)

echo "=== evidence ==="
echo "log:          $LOG"
echo "verdict:      $VERDICT   (退出码 + 判决行 + 未捕获崩溃 三项同看；DID_NOT_RUN = 没跑起来，不是被拒绝)"
# 判决行单独一行打出来：没有判决行时这一行会把命令行、退出码、stderr 首行原样摆出来。
unimute_no_judgement_report "$LOG" "${CODE:-1}" "$RECIPE" "$STDERR_LOG"
echo "exit:         $CODE   child_exit=${child_exit:-none}   progress_steps=$progress_steps (step= 行 $step_lines)"
echo "refusal:      ${refusal_code:-none}   failure_page: ${failure_code:-none}"
echo "atlas:        $atlas"
echo "spawn area:   $spawn_lines lines over ${elapsed}s wall clock  first=${spawn_first:-none} last=${spawn_last:-none}"
echo "tick lines:   $tick_lines   first=${tick_first:-none} last=${tick_last:-none}"
echo "stop:         $stop_reason   (deadline = 脚本到点杀了子进程，只证明它当时还活着；这一档不是通过)"
echo "main loop:    $lag_lines line(s) matching \"Can't keep up | 后运行了\"（主循环判据）"
echo "brand leaks:  $brand / surface=$brand_surface   (品牌面里的 Forge/FML/earlydisplay/KnotClient，必须为 0)$brand_note"
echo 'main exceptions: '"$crashes"
VERDICT_LINE="SANDBOX_VERDICT verdict=$VERDICT judgement=$judgement elapsed=${elapsed}s stop=$stop_reason crash_source=${crash_source:-none} exit=$CODE child_exit=${child_exit:-none} progress_steps=$progress_steps main_exceptions=$crashes refusal=${refusal_code:-none} atlas=$atlas spawn=$spawn_lines tick_lines=$tick_lines brand_leaks=$brand brand_surface=${brand_surface:-0}"
echo "$VERDICT_LINE"
# 判决行**同时写进日志本身**：日志是会被单独拿走判读的东西（CI artifact 就只上传它），
# 而这一行刚才只在终端上。判据脚本读日志时找不到它，就会报「判决行缺失」——
# 而那时的实际形态是「跑完了、判决就在终端里」。实测踩过一次（run 46714382640）。
echo "$VERDICT_LINE" >> "$LOG"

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
