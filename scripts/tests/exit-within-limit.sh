#!/usr/bin/env bash
# 退出路径的自证（**不启动游戏、不碰 GL**）：`UnimuteEntry` 决定退出码之后，进程必须在 10 秒内真的退出，
# 而且「按条款拒绝」与「加载器自己崩了」在退出码上是两个数。
#
# 为什么要有这一条：实测 `LoaderMain` 在 OutOfMemoryError 之后打了异常首行，进程又挂了近 15 分钟才消失
# （关闭钩子等在 AWT / 游戏线程上，System.exit 回不来）。`boot/**` 这一侧的承诺是：
#   - 退出码唯一：拒绝 1、崩溃 3、正常 0，都在 `main` 的同一个出口里定下来；
#   - 一定退得掉：决定退出码之后再给关闭钩子 5 秒，到点 `halt`（同一个码）。
# 宿主那一侧（`host/**`）管的是「不留拖着进程的非守护线程」，这边只兜「万一有」。
#
# 三个用例各自起一个独立 JVM，由 shell 计时（进程内测不了「进程什么时候没的」）：
#   A 拒绝 + 一个睡 10 分钟的非守护线程     → 退出码 1，10 秒内退出
#   B 崩溃（连 --gameDir 都解析不了）        → 退出码 3，10 秒内退出，且有 UNIMUTE_CRASH 行
#   C 拒绝 + 一个永远不退的关闭钩子          → 退出码仍是 1，靠 5 秒兜底退出（证「钩子挂住也退得掉」）
#
# 为什么必须 headless：有图形环境时失败页会**停在那儿等玩家读**（那是设计，不是挂死），
# 计时就变成「等人」而不是「等退出」。那条等待在代码里是可判定的：`BootFailureWindow.showable()`
# 为真才等，且会打一行 `UNIMUTE_FAILURE page=shown wait=user`；无头时打 `page=skipped reason=headless`
# 并且**不等**。
#
# **本脚本的判据只覆盖无头路径**：图形路径（等玩家关窗）不在它的判据内——拿这个脚本去判图形路径
# 会得出相反的结论（「5300ms 没退 = 失败」）。要判图形路径另写一条，判据是「窗口存在则必须等、
# 且等的时候退出码已经确定」。
#
# 用法：bash scripts/tests/exit-within-limit.sh
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
JAVA_HOME=${JAVA_HOME:-/d/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d}
JAVAC="$JAVA_HOME/bin/javac"
JAVA="$JAVA_HOME/bin/java"
CLASSES="$REPO/build/classes/java/main"
ENTRY_JAR=$(ls "$REPO"/dist/unimute-boot-*.jar 2>/dev/null | head -1 || true)
LIMIT_MS=10000

[ -x "$JAVAC" ] || { echo "找不到 javac: $JAVAC（用 JAVA_HOME 指一套 JDK）" >&2; exit 2; }
[ -d "$CLASSES" ] || { echo "找不到 $CLASSES：先跑 ./gradlew compileJava" >&2; exit 2; }

WORK=$(mktemp -d)
cleanup() { rm -rf "$WORK"; }
trap cleanup EXIT
mkdir -p "$WORK/src/probe" "$WORK/out" "$WORK/game"

# 整条 classpath 都必须转成 Windows 形式：里面混着 /c/... 与 C:\... 时 JVM 找不到类，
# 而那种失败看起来像「探针自己崩了」，与被测的出口路径毫无关系（实测过一次，卡在那儿 90 秒）。
CP="$(cygpath -w "$CLASSES")"
if [ -n "$ENTRY_JAR" ]; then
    CP="$CP;$(cygpath -w "$ENTRY_JAR")"
fi

cat > "$WORK/src/probe/ExitProbe.java" <<'JAVA'
package probe;

import dev.unimute.boot.UnimuteEntry;

/**
 * 退出路径探针：先按用例布好局（非守护线程 / 挂住的关闭钩子），再调真实入口 `UnimuteEntry.main`。
 *
 * <p>它自己不会返回：入口决定退出码之后就 `System.exit`，所以这个进程活多久、以什么码结束，
 * 全是被测那条出口路径说了算——这正是要量的东西。
 *
 * <p>B 用例的非法路径由**探针自己**造（一个 NUL 字符），不从命令行来：shell 传递不了 NUL，
 * 而这条用例要的正是「连 gameDir 都解析不了」那一步。
 */
public final class ExitProbe {

    private ExitProbe() {}

    public static void main(String[] args) throws Exception {
        String mode = args[0];
        String gameDirectory = args.length > 1 ? args[1] : "";
        if (mode.equals("A") || mode.equals("B")) {
            Thread holder = new Thread(ExitProbe::sleepForever, "probe-non-daemon");
            holder.setDaemon(false);
            holder.start();
        }
        if (mode.equals("C")) {
            Thread holder = new Thread(ExitProbe::sleepForever, "probe-non-daemon");
            holder.setDaemon(false);
            holder.start();
            Runtime.getRuntime().addShutdownHook(new Thread(ExitProbe::sleepForever, "probe-hanging-hook"));
        }
        String directory = mode.equals("B") ? new String(new char[] {0}) : gameDirectory;
        UnimuteEntry.main(new String[] {"--gameDir", directory});
        // 走到这里说明入口自己返回了而没有退出——那本身就是缺陷，明确地把它记下来。
        System.out.println("PROBE_ENTRY_RETURNED_WITHOUT_EXIT");
    }

    private static void sleepForever() {
        while (true) {
            try {
                Thread.sleep(600000L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
JAVA

OUT=$(cygpath -w "$WORK/out")
if ! "$JAVAC" -encoding UTF-8 -d "$OUT" -cp "$(cygpath -w "$CLASSES")$( [ -n "$ENTRY_JAR" ] && printf ';%s' "$(cygpath -w "$ENTRY_JAR")" )" \
        "$(cygpath -w "$WORK/src/probe/ExitProbe.java")"; then
    echo "FAIL  编译探针（ExitProbe）" >&2
    exit 1
fi

passed=0
failed=0
check() {
    if [ "$2" = "1" ]; then
        passed=$((passed + 1))
        echo "PASS  $1"
    else
        failed=$((failed + 1))
        echo "FAIL  $1 — $3"
    fi
}

run_case() {
    local name=$1 mode=$2 directory=$3 want_code=$4 want_marker=$5 second_marker=${6:-}
    local out="$WORK/$name.log"
    local start end elapsed code
    start=$(date +%s%3N)
    # 在临时目录里跑：B 用例是「连 gameDir 都解析不了」，证据会落到当前目录；在工作树里跑就会往仓库里
    # 丢 crash-reports/ 与 unimute-report.json（实测过一次，工作树被探针弄脏）。
    ( cd "$WORK" && "$JAVA" -Dstdout.encoding=UTF-8 -Djava.awt.headless=true -cp "$OUT;$CP" \
        probe.ExitProbe "$mode" "$directory" ) > "$out" 2>&1
    code=$?
    end=$(date +%s%3N)
    elapsed=$((end - start))

    check "$name 退出码 $want_code（实际 $code）" "$([ "$code" -eq "$want_code" ] && echo 1 || echo 0)" \
        "$(tail -3 "$out")"
    check "$name ${LIMIT_MS}ms 内退出（实际 ${elapsed}ms）" "$([ "$elapsed" -lt "$LIMIT_MS" ] && echo 1 || echo 0)" "实际 ${elapsed}ms"
    if [ -n "$want_marker" ]; then
        if grep -qa "$want_marker" "$out"; then
            check "$name 证据行含 $want_marker" 1 ''
        else
            check "$name 证据行含 $want_marker" 0 "$(tail -5 "$out")"
        fi
    fi
    if [ -n "$second_marker" ]; then
        if grep -qa "$second_marker" "$out"; then
            check "$name 证据行含 $second_marker" 1 ''
        else
            check "$name 证据行含 $second_marker" 0 "$(tail -5 "$out")"
        fi
    fi
    if grep -qa "PROBE_ENTRY_RETURNED_WITHOUT_EXIT" "$out"; then
        check "$name 入口没有「返回而不退出」" 0 "入口自己返回了"
    else
        check "$name 入口没有「返回而不退出」" 1 ''
    fi
}

# A：拒绝（空的 gameDir 没有版本 json）+ 一个睡 10 分钟的非守护线程
# 第二枚断言就是「等不等玩家」那条：无头时必须明说跳过，而不是安静地少画一个窗口。
run_case "A-拒绝" "A" "$(cygpath -w "$WORK/game")" 1 "UNIMUTE_LAUNCH_REFUSED"     "UNIMUTE_FAILURE page=skipped reason=headless"
# B：崩溃（探针把 --gameDir 造成非法路径，连路径都解析不了）+ 非守护线程
run_case "B-崩溃" "B" "-" 3 "UNIMUTE_CRASH source=boot code=INTERNAL_DEFECT"
# C：拒绝 + 永远不返回的关闭钩子——这一条只能靠 5 秒兜底退出
run_case "C-钩子挂住" "C" "$(cygpath -w "$WORK/game")" 1 "UNIMUTE_LAUNCH_REFUSED"

echo "== 汇总 passed=$passed failed=$failed"
[ "$failed" -eq 0 ] || exit 1
