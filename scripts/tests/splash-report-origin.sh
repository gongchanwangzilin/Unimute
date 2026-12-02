#!/usr/bin/env bash
# 启动屏「模组」那一格读盘上报告的四种来源（**不启动游戏、不碰 GL**：纯 javac + 一个探针 + shell）。
#
# 要证的六件事，每条都对应一次真实代价：
#   1. 盘上没有报告 → NONE（「还没开始写」是正常状态，不是缺陷）；
#   2. 本进程写的报告 → THIS_RUN（判据是 run 身份，不是文件时间）；
#   3. 上一个进程写的报告 → OTHER_RUN（不许把旧账贴到这一件上）；
#   4. **半截 JSON → UNREADABLE，且不抛**：上一个进程被强杀时留下的就是这种文件，
#      而抛出去没人接 = 整次启动以未捕获异常收场，模组一个都还没看；
#   5. 读不出来时码 `UI_LOAD_REPORT_UNREADABLE` + 原因必须落进台账（缺陷要响，只是不拿启动来响）；
#   6. 读不出来时**不许**把状态说成 THIS_RUN/OTHER_RUN（折成任何一种都是替坏文件撒谎）。
#
# 用法：bash scripts/tests/splash-report-origin.sh
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
JAVA_HOME=${JAVA_HOME:-/d/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d}
JAVAC="$JAVA_HOME/bin/javac"
JAVA="$JAVA_HOME/bin/java"
JAR_DIR=${JAR_DIR:-$HOME/.capy/work/mc-sandbox/tools}
FAILED=0
PASSED=0
WORK=$(mktemp -d)

pass() { echo "PASS  $1"; PASSED=$((PASSED + 1)); }
fail() { echo "FAIL  $1"; FAILED=$((FAILED + 1)); }
cleanup() { rm -rf "$WORK"; }
trap cleanup EXIT

[ -x "$JAVAC" ] || { echo "找不到 javac: $JAVAC（用 JAVA_HOME 指一个 JDK）" >&2; exit 2; }
for jar in jackson-core-2.23.0.jar jackson-databind-2.23.0.jar jackson-annotations-2.23.jar; do
    [ -f "$JAR_DIR/$jar" ] || { echo "找不到 $JAR_DIR/$jar（用 JAR_DIR 指 jackson 目录）" >&2; exit 2; }
done
CP_JARS="$(cygpath -w "$JAR_DIR/jackson-core-2.23.0.jar");$(cygpath -w "$JAR_DIR/jackson-databind-2.23.0.jar");$(cygpath -w "$JAR_DIR/jackson-annotations-2.23.jar");$(cygpath -w "$JAR_DIR/asm-9.10.1.jar")"
SRC="$(cygpath -w "$REPO/src/main/java")"

# 探针：与 SplashMods 同包（它的 originOf 是包内可见，被测的是产品那一个，不是仿写）。
cat > "$WORK/SplashProbe.java" <<'JAVA'
package dev.unimute.boot.ui;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class SplashProbe {
    public static void main(String[] args) throws Exception {
        Path gameDir = Path.of(args[0]);
        // 「本进程写的」只能由**同一个 JVM** 自己写：run 身份是 pid + JVM 启动时刻，
        // 换个进程去写，被判成 OTHER_RUN 才是对的——所以这一档必须在探针里写、探针里读。
        if (args.length > 1 && "write-then-read".equals(args[1])) {
            java.nio.file.Files.writeString(
                    gameDir.resolve(SplashMods.REPORT_FILE),
                    new dev.unimute.failure.LoadReport(List.of()).toJson().toPrettyString());
        }
        List<String> ledger = new ArrayList<>();
        SplashMods.Origin origin = SplashMods.originOf(gameDir, ledger::add);
        System.out.println("origin=" + origin.name());
        for (String line : ledger) {
            System.out.println("ledger " + line);
        }
    }
}
JAVA

mkdir -p "$WORK/classes"

# 编译失败必须当场看见原文：把编译器输出吞掉再往下跑，红的样子会变成「类找不到」——
# 那是脚本自己的静默跳过，正是这份自测要证的那类形态。
compile_or_die() {
    if ! "$JAVAC" -nowarn -J-Duser.language=en -cp "$CP_JARS" -sourcepath "$SRC" \
            -d "$(cygpath -w "$WORK/classes")" "$@" > "$WORK/javac.log" 2>&1; then
        echo "javac 失败：" >&2
        cat "$WORK/javac.log" >&2
        exit 2
    fi
}

# -sourcepath 指向产品源码：同伴类（CapabilityGapCodes 等）由 javac 按需取源，
# 不在这里手抄一份类清单——清单会漂，源不会。
compile_or_die \
    "$(cygpath -w "$REPO/src/main/java/dev/unimute/boot/ui/SplashMods.java")" \
    "$(cygpath -w "$WORK/SplashProbe.java")"
RUN_CP="$(cygpath -w "$WORK/classes");$CP_JARS"

# 一份「本进程写的」报告：形状取产品自己的 toJson()，run 身份取产品自己的 putRunIdentity()。
cat > "$WORK/WriteReport.java" <<'JAVA'
import dev.unimute.failure.LoadReport;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;

public final class WriteReport {
    public static void main(String[] args) throws Exception {
        ObjectNode root = new LoadReport(java.util.List.of()).toJson();
        if ("stale".equals(args[1])) {
            ((ObjectNode) root.get("run")).put("pid", 1L);
        }
        Files.writeString(Path.of(args[0]), root.toPrettyString());
    }
}
JAVA
if ! "$JAVAC" -nowarn -J-Duser.language=en -cp "$RUN_CP" -d "$(cygpath -w "$WORK/classes")"         "$(cygpath -w "$WORK/WriteReport.java")" > "$WORK/javac2.log" 2>&1; then
    echo "javac 失败：" >&2
    cat "$WORK/javac2.log" >&2
    exit 2
fi

run_probe() {
    local dir=$1
    "$JAVA" -cp "$RUN_CP" dev.unimute.boot.ui.SplashProbe "$(cygpath -w "$dir")" 2>&1
}

# 1) 没有报告
G1=$WORK/g1; mkdir -p "$G1"
OUT1=$(run_probe "$G1")
if grep -q "origin=NONE" <<<"$OUT1" && [ -z "$(grep '^ledger ' <<<"$OUT1")" ]; then
    pass "没有报告 → NONE，且不留台账（这是正常状态，不是缺陷）"
else
    fail "没有报告时判错了：$OUT1"
fi

# 2) 本进程写的：同一个 JVM 写、再读（跨进程写出来的必然是 OTHER_RUN，那个方向由第 3 档证）
G2=$WORK/g2; mkdir -p "$G2"
OUT2=$("$JAVA" -cp "$RUN_CP" dev.unimute.boot.ui.SplashProbe "$(cygpath -w "$G2")" write-then-read 2>&1)
if grep -q "origin=THIS_RUN" <<<"$OUT2" && [ -z "$(grep '^ledger ' <<<"$OUT2")" ]; then
    pass "本进程写的报告 → THIS_RUN（判据是 run 身份）"
else
    fail "本进程写的报告判错了：$OUT2"
fi

# 3) 别的进程写的
G3=$WORK/g3; mkdir -p "$G3"
"$JAVA" -cp "$RUN_CP" WriteReport "$(cygpath -w "$G3/unimute-report.json")" stale >/dev/null 2>&1
OUT3=$(run_probe "$G3")
if grep -q "origin=OTHER_RUN" <<<"$OUT3"; then
    pass "别的进程写的报告 → OTHER_RUN（不把旧账贴到这一件上）"
else
    fail "旧报告判错了：$OUT3"
fi

# 4)+5)+6) 半截 JSON：被强杀时留下的形态。这里必须「判 UNREADABLE + 记账 + 不抛」
G4=$WORK/g4; mkdir -p "$G4"
printf '{"reportVersion":1,"artifacts":[{"name":"sodium"' > "$G4/unimute-report.json"
OUT4=$(run_probe "$G4")
CODE4=$?
if [ "$CODE4" -eq 0 ] \
    && grep -q "origin=UNREADABLE" <<<"$OUT4" \
    && grep -q "code=UI_LOAD_REPORT_UNREADABLE" <<<"$OUT4" \
    && grep -q "^ledger " <<<"$OUT4" \
    && ! grep -q "origin=THIS_RUN\|origin=OTHER_RUN" <<<"$OUT4"; then
    pass "半截 JSON → UNREADABLE + 码与原因进台账 + 进程照常退出（退出码 $CODE4）"
else
    fail "半截 JSON 处理错了（退出码 $CODE4）：$OUT4"
fi

# 7) 反面对照：正常报告不许被判成 UNREADABLE（否则上面那条「半截必 UNREADABLE」恒真、判据作废）
if ! grep -q "origin=UNREADABLE" <<<"$OUT2" <<<"$OUT3"; then
    pass "反面对照：好报告不会被判成 UNREADABLE"
else
    fail "好报告被判成 UNREADABLE，判据恒真：$OUT2 / $OUT3"
fi

echo
if [ "$FAILED" -eq 0 ]; then
    echo "全部通过（$PASSED 条）"
else
    echo "$FAILED 条失败"
fi
exit "$FAILED"
