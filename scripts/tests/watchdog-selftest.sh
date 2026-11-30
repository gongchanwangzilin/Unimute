#!/usr/bin/env bash
# 看门狗的自证（**不启动游戏、不碰 GL**：纯 javac + 一个假主线程 + shell）。
#
# 要证的五件事，每条都对应一次真实代价：
#   1. 逐段心跳写得出来，且 stage= 带两套前缀（boot: / mod:）——混义会让下次卡死更难查；
#   2. 某一段超预算时**按时转储**，转储里有 stage=、预算、线程栈、宿主快照、日志尾巴；
#   3. 段超预算**不退出**（慢但正常的机器不该被杀）；
#   4. 硬上限到点 → 转储 + 退出码 90（单列，不与 1/3 撞）；
#   5. 内存刹车 → 转储 + 退出码 90；关掉开关时不产生任何文件；
#   6. 启动即公布阶段表（宿主侧按字段名反射读常量，拼错只会让某格心跳缺席，所以表要能当场对照）。
#
# 用法：bash scripts/tests/watchdog-selftest.sh
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
JAVA_HOME=${JAVA_HOME:-/d/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d}
JAVAC="$JAVA_HOME/bin/javac"
JAVA="$JAVA_HOME/bin/java"
FAILED=0
PASSED=0
WORK=$(mktemp -d)

pass() { echo "PASS  $1"; PASSED=$((PASSED + 1)); }
fail() { echo "FAIL  $1"; FAILED=$((FAILED + 1)); }
cleanup() { rm -rf "$WORK"; }
trap cleanup EXIT

[ -x "$JAVAC" ] || { echo "找不到 javac: $JAVAC（用 JAVA_HOME 指一个 JDK）" >&2; exit 2; }

# 假主线程：逐段推进 / 在某段卡住 / 灌满堆。它只用 Watchdog 的公开 API，不碰任何游戏类。
cat > "$WORK/WatchdogProbe.java" <<'JAVA'
import dev.unimute.boot.watchdog.Watchdog;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class WatchdogProbe {
    public static void main(String[] args) throws Exception {
        String mode = args[0];
        Path gameDir = Path.of(args[1]);
        Watchdog.start(gameDir);
        Watchdog.note("mods", "3 个：a.jar, b.jar, c.jar");
        Watchdog.note("mappings", "mojmap-intermediary-5e1a8709.tiny");
        Watchdog.stage(Watchdog.STAGE_ARGUMENTS, "gameDir=" + gameDir, 0);
        switch (mode) {
            case "advance" -> advance();
            case "stall" -> stall();
            case "deadline" -> deadline();
            case "memory" -> memory();
            case "backwards" -> backwards();
            default -> throw new IllegalArgumentException("未知模式 " + mode);
        }
    }

    private static void advance() throws Exception {
        // 用常量发阶段：常量值写错时，下面按字面量做的 grep 立刻红——验的是真值，不是「两处一致」的自说。
        String[] stages = {Watchdog.STAGE_HOST_LOADER, Watchdog.STAGE_CLIENT_JAR, Watchdog.STAGE_MODS_SCAN,
            Watchdog.STAGE_REGISTRY_ACTIVE, Watchdog.STAGE_MOD_CTOR, Watchdog.STAGE_MOD_SIDE_DIST,
            Watchdog.STAGE_MOD_CONFIG, Watchdog.STAGE_MOD_EVENTBUS, Watchdog.STAGE_MOD_REGISTRY,
            Watchdog.STAGE_MOD_ITEMS, Watchdog.STAGE_MOD_FLUIDS, Watchdog.STAGE_MOD_CAPABILITIES,
            Watchdog.STAGE_MOD_NETWORK, Watchdog.STAGE_MOD_CLIENT, Watchdog.STAGE_MOD_UTIL,
            Watchdog.STAGE_MOD_FML_MISC, Watchdog.STAGE_MOD_MISC, Watchdog.STAGE_MAIN_LOOP};
        int[] classes = {0, 0, 0, 0, 5, 2, 3, 5, 5, 4, 5, 2, 3, 6, 3, 3, 13, 0};
        for (int index = 0; index < stages.length; index++) {
            if (stages[index].equals("boot:registry-active")) {
                Watchdog.note(Watchdog.NOTE_REGISTRY_ACTIVE, "true");
            }
            if (stages[index].equals("mod:misc")) {
                Watchdog.note(Watchdog.NOTE_MODS_CONSTRUCTED, "3/3");
            }
            Watchdog.stage(stages[index], "第 " + index + " 段", classes[index]);
            Thread.sleep(120L);
        }
        Watchdog.complete();
        Thread.sleep(500L);
    }

    private static void stall() throws Exception {
        // 卡在注册表激活**之前**的模组构造：转储必须能说出 registry.active=false
        Watchdog.note(Watchdog.NOTE_REGISTRY_ACTIVE, "false");
        Watchdog.note(Watchdog.NOTE_MODS_CONSTRUCTED, "1/4");
        Watchdog.stage(Watchdog.STAGE_REGISTRY_ACTIVE, "还没激活", 0);
        Watchdog.stage(Watchdog.STAGE_MOD_ITEMS, "卡在这一段", 4);
        Thread.sleep(9_000L);
    }

    private static void deadline() throws Exception {
        Watchdog.stage(Watchdog.STAGE_MOD_REGISTRY, "等硬上限", 5);
        Thread.sleep(60_000L);
    }

    private static void memory() throws Exception {
        List<byte[]> hog = new ArrayList<>();
        // 慢慢灌：内存刹车要的是「持续高位」，一次灌到 OOM 就只会看到 OOM，看不到刹车。
        for (int index = 0; index < 200; index++) {
            hog.add(new byte[1 << 20]);
            Thread.sleep(150L);
        }
    }

    private static void backwards() throws Exception {
        Watchdog.stage(Watchdog.STAGE_MODS_SCAN, "先扫模组", 0);
        Watchdog.stage(Watchdog.STAGE_MOD_CTOR, "开始构造", 5);
        Watchdog.stage(Watchdog.STAGE_CLIENT_JAR, "往回跳（接线错）", 0);
        Thread.sleep(500L);
    }
}
JAVA

mkdir -p "$WORK/classes"
"$JAVAC" -nowarn -d "$(cygpath -w "$WORK/classes")" \
    "$(cygpath -w "$REPO/src/main/java/dev/unimute/boot/watchdog/Watchdog.java")" \
    "$(cygpath -w "$WORK/WatchdogProbe.java")" || { echo "javac 失败" >&2; exit 2; }
CP=$(cygpath -w "$WORK/classes")

# 造一个游戏目录：既有 logs/latest.log（150 行，验「只取最后 100 行」），也有空间放心跳与转储。
make_game_dir() {
    local dir=$1
    mkdir -p "$dir/logs"
    local index
    for index in $(seq 1 150); do
        echo "[00:00:0$((index % 10))] [main/INFO]: log-line-$index" >> "$dir/logs/latest.log"
    done
    echo "$dir"
}

dump_of() {
    find "$1" -maxdepth 1 -name 'unimute-watchdog-dump-*.txt' | head -1
}

# 1) 逐段推进：14 段都写进心跳，含 boot:/mod: 前缀与预算，且不产生转储
G1=$(make_game_dir "$WORK/g1")
"$JAVA" -Dunimute.watchdog.minStageSec=60 -cp "$CP" WatchdogProbe advance "$(cygpath -w "$G1")" >/dev/null 2>&1
HB1="$G1/unimute-watchdog.log"
if [ -f "$HB1" ] \
    && grep -q 'stage=mod:items' "$HB1" \
    && grep -q 'stage=mod:fml-misc' "$HB1" \
    && grep -q 'stage=boot:registry-active' "$HB1"     && grep -q 'stage=boot:main-loop' "$HB1" \
    && grep -q 'budget_s=' "$HB1" \
    && grep -q 'classes=4' "$HB1" \
    && grep -q 'watchdog done' "$HB1" \
    && [ -z "$(dump_of "$G1")" ]; then
    pass "逐段心跳齐全（$(grep -c 'stage=' "$HB1") 行），两套前缀都在，且没有误转储"
else
    fail "逐段心跳不对（心跳=$(wc -l < "$HB1" 2>/dev/null) 行，转储=$(dump_of "$G1")）"
fi

# 2) 段超预算：budget = max(2, 4 × 100ms) = 2s，主线程卡 9s → 约 3~5s 内转储，**进程不退出**
G2=$(make_game_dir "$WORK/g2")
START2=$(date +%s)
"$JAVA" -Dunimute.watchdog.minStageSec=2 -Dunimute.watchdog.perClassMs=100 \
    -cp "$CP" WatchdogProbe stall "$(cygpath -w "$G2")" >/dev/null 2>&1
CODE2=$?
ELAPSED2=$(( $(date +%s) - START2 ))
D2=$(dump_of "$G2")
if [ "$CODE2" -eq 0 ] && [ "$ELAPSED2" -ge 8 ] && [ -n "$D2" ]; then
    pass "段超预算时转储且不退出（退出码 0，跑了 ${ELAPSED2}s）"
else
    fail "段超预算的行为不对（退出码 $CODE2，耗时 ${ELAPSED2}s，转储 ${D2:-无}）"
fi
if [ -n "$D2" ] \
    && grep -q '^reason=stage-timeout' "$D2" \
    && grep -q '^stage=mod:items' "$D2" \
    && grep -q 'stage_budget_ms=2000' "$D2" \
    && grep -q '## 线程' "$D2" \
    && grep -q 'dev.unimute.boot.watchdog.Watchdog' "$D2"     && grep -q '## 关键状态位' "$D2"     && grep -qx 'registry.active=false' "$D2"     && grep -qx 'mods.constructed=1/4' "$D2" \
    && grep -q '^mods=3 个' "$D2" \
    && grep -q 'log-line-150' "$D2" \
    && [ "$(grep -c 'log-line-' "$D2")" -eq 100 ]; then
    pass "转储内容齐全（stage= / 预算 / 线程栈 / 快照 / 日志尾 100 行）"
else
    fail "转储内容缺东西（$D2）"
fi

# 3) 硬上限：deadline=3s、段预算放到 60s → 只可能被 deadline 打断，退出码必须是 90
G3=$(make_game_dir "$WORK/g3")
"$JAVA" -Dunimute.watchdog.deadlineSec=3 -Dunimute.watchdog.minStageSec=60 \
    -cp "$CP" WatchdogProbe deadline "$(cygpath -w "$G3")" >/dev/null 2>&1
CODE3=$?
D3=$(dump_of "$G3")
if [ "$CODE3" -eq 90 ] && [ -n "$D3" ] && grep -q '^reason=deadline' "$D3" && grep -q '^stage=mod:registry' "$D3"; then
    pass "硬上限到点：转储 + 退出码 90（不与 1/3 撞）"
else
    fail "硬上限行为不对（退出码 $CODE3，转储 ${D3:-无}）"
fi

# 4) 内存刹车：堆压到 60% 且持续 1s → 转储 + 退出 90
G4=$(make_game_dir "$WORK/g4")
"$JAVA" -Xmx64m -Dunimute.watchdog.heapPercent=50 -Dunimute.watchdog.heapHoldSec=1 \
    -Dunimute.watchdog.minStageSec=60 -Dunimute.watchdog.deadlineSec=120 \
    -cp "$CP" WatchdogProbe memory "$(cygpath -w "$G4")" >/dev/null 2>&1
CODE4=$?
D4=$(dump_of "$G4")
if [ "$CODE4" -eq 90 ] && [ -n "$D4" ] && grep -q '^reason=memory' "$D4"; then
    pass "内存刹车：转储 + 退出码 90（reason=memory）"
else
    fail "内存刹车没生效（退出码 $CODE4，转储 ${D4:-无}）"
fi

# 5) 关掉开关：一个文件都不许产生
G5=$(make_game_dir "$WORK/g5")
"$JAVA" -Dunimute.watchdog.off=1 -cp "$CP" WatchdogProbe advance "$(cygpath -w "$G5")" >/dev/null 2>&1
CODE5=$?
if [ "$CODE5" -eq 0 ] && [ ! -f "$G5/unimute-watchdog.log" ] && [ -z "$(dump_of "$G5")" ]; then
    pass "开关关掉时心跳与转储都不产生"
else
    fail "开关关掉后仍然产出了文件（退出码 $CODE5）"
fi

# 6) 阶段顺序校验：往回跳必须当场打一行（这是看门狗消费 STAGE_ORDER 的地方）
G6=$(make_game_dir "$WORK/g6")
"$JAVA" -Dunimute.watchdog.minStageSec=60 -cp "$CP" WatchdogProbe backwards "$(cygpath -w "$G6")" >/dev/null 2>&1
HB6="$G6/unimute-watchdog.log"
if [ -f "$HB6" ] && grep -q 'WATCHDOG_STAGE_BACKWARDS' "$HB6"     && grep -q 'from=mod:mod-ctor to=boot:client-jar' "$HB6"; then
    pass "阶段往回跳时当场留痕（from=mod:mod-ctor to=boot:client-jar）"
else
    fail "阶段往回跳没有留痕（$HB6）"
fi

# 7) 启动即公布阶段表：宿主侧按字段名反射读常量，拼错了不会崩、只会让某格心跳永远缺席，
#    所以表必须在启动第一秒就写下来，且逐条带下标——两种读法（按字段名 / 按下标）都能对照原文。
if [ -f "$HB1" ]     && grep -q 'WATCHDOG_STAGES count=19 first=boot:args last=boot:main-loop' "$HB1"     && grep -q '0=boot:args ' "$HB1"     && grep -q '18=boot:main-loop' "$HB1"     && grep -q '5=mod:mod-ctor' "$HB1"; then
    pass "启动即公布阶段表（19 段，首尾与下标都对得上）"
else
    fail "阶段表没有公布或下标不对（$HB1）"
fi

echo
if [ "$FAILED" -eq 0 ]; then
    echo "全部通过（$PASSED 条）"
else
    echo "$FAILED 条失败"
fi
exit "$FAILED"
