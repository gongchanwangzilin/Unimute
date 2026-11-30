#!/usr/bin/env bash
# 启动前选择窗的自证（**不启动游戏、不碰 GL、不碰仲裁模型**：纯 javac + 一个探针 + shell）。
#
# 这个窗的契约只有一句：**它自己不产生决定**。所以这里要证的正好是「决定的三种形态各自成立」：
#   1. 回车 = 交出当前高亮的下标，且**窗上画的那一行真的就是交出去那一行**（读者视角，不是产物自述）；
#   2. 关窗 / Esc = `-1`（玩家没选），调用方据此拒装并停——不许返回一个「看起来像选了」的 0；
#   3. 没有图形环境 = 带码抛出 `UI_LAUNCH_CHOICE_UNAVAILABLE`，同样不返回默认值。
# 另外三条闸门：非 ASCII 的行不许上屏（早期界面只许 ASCII）；选项数超过内容行数就抛；
# 内容行里夹带排版（' > ' 前缀/一整行分隔线）就抛——排版只有窗口一个来源，不叠两套。
#
# 键模式都要真实 AWT：`enter / up,enter / down,enter / cancel` 走的是**真实键绑定**
# （`processKeyBinding` → InputMap → ActionMap），不是直接调动作方法——后者只能证明方法能跑，
# 证明不了「按这个键会到那个方法」，而后者才是玩家按下的东西。
#
# 用法：bash scripts/tests/launch-choice-window.sh
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
JAVA_HOME=${JAVA_HOME:-/d/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d}
JAVAC="$JAVA_HOME/bin/javac"
JAVA="$JAVA_HOME/bin/java"
FAILED=0
PASSED=0
WORK=$(mktemp -d)
NL=$'\n'

pass() { echo "PASS  $1"; PASSED=$((PASSED + 1)); }
fail() { echo "FAIL  $1"; FAILED=$((FAILED + 1)); }
cleanup() { rm -rf "$WORK"; }
trap cleanup EXIT

[ -x "$JAVAC" ] || { echo "找不到 javac: $JAVAC（用 JAVA_HOME 指一个 JDK）" >&2; exit 2; }
SRC="$(cygpath -w "$REPO/src/main/java")"

cat > "$WORK/LaunchChoiceWindowProbe.java" <<'JAVA'
import dev.unimute.boot.launchchoice.LaunchChoiceWindow;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntSupplier;

/** 选择窗探针：只调公开入口。仲裁类型这里本来就取不到——那正是这层该有的样子。 */
public final class LaunchChoiceWindowProbe {

    private static final String TITLE = "Unimute - conflict check before launch";

    /**
     * 内容行（模型那一半：标题、说明、两栏树、三条选项标签），**不带任何排版**：
     * `> ` 前缀、分隔线、提示行都归窗口加。最后三行是选项，与 optionCount=3 对齐。
     *
     * <p>**这是手写的排版样例，不是任何一次真实判定。** 用 example-a / example-b 这种一眼假的占位名，
     * 并自带一行 SAMPLE，正是因为上一版用了真实模组名，被当成「仲裁层判这两者互斥」的证据读。
     */
    private static List<String> content() {
        List<String> lines = new ArrayList<>();
        lines.add(" INFO  conflict  example-a vs example-b");
        lines.add(" SAMPLE DATA - layout example, not a real verdict");
        lines.add(" both declare the same domain");
        lines.add("[A] ExampleA  (3 jar) | [B] ExampleB  (2 jar)");
        lines.add("  - example-a-0.jar            |   - example-b-0.jar");
        lines.add("Keep ExampleA   (moves 2 jar)");
        lines.add("Keep ExampleB   (moves 3 jar)");
        lines.add("Disable all of them   (moves 5 jar)");
        return lines;
    }

    private static List<String> withCjk() {
        List<String> lines = new ArrayList<>(content());
        lines.add(1, " 中");
        return lines;
    }

    /** 排版被留在内容行里（模型那一半越界）：'> ' 前缀该被窗口当场回。 */
    private static List<String> withLayout() {
        List<String> lines = new ArrayList<>(content());
        lines.set(lines.size() - 3, " > Keep ExampleA   (moves 2 jar)");
        return lines;
    }

    public static void main(String[] args) {
        String mode = args.length > 0 ? args[0] : "select";
        List<String> lines = content();
        switch (mode) {
            case "headless" -> report("headless", () -> LaunchChoiceWindow.ask(TITLE, lines, 3));
            case "ascii" -> report("ascii", () -> LaunchChoiceWindow.ask(TITLE, withCjk(), 3));
            case "shape" -> report("shape", () -> LaunchChoiceWindow.ask(TITLE, lines, 9));
            case "layout" -> report("layout", () -> LaunchChoiceWindow.ask(TITLE, withLayout(), 3));
            case "select" -> selected(lines);
            default -> throw new IllegalArgumentException("探针不认识的模式：" + mode);
        }
    }

    private static void report(String mode, IntSupplier action) {
        try {
            int value = action.getAsInt();
            System.out.println("UNEXPECTED mode=" + mode + " returned=" + value);
        } catch (IllegalStateException | IllegalArgumentException expected) {
            String message = expected.getMessage();
            int colon = message.indexOf('：');
            System.out.println("code=" + (colon > 0 ? message.substring(0, colon) : message));
            System.out.println("detail=" + message);
        }
    }

    private static void selected(List<String> lines) {
        Thread watchdog = new Thread(() -> {
            try {
                Thread.sleep(25_000L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
            System.out.println("RESULT=timeout");
            System.out.flush();
            Runtime.getRuntime().halt(9);
        });
        watchdog.setDaemon(true);
        watchdog.start();
        int index = LaunchChoiceWindow.ask(TITLE, lines, 3);
        System.out.println("RESULT=" + index);
        System.out.flush();
        Runtime.getRuntime().halt(0);
    }
}
JAVA

if ! "$JAVAC" -nowarn -encoding UTF-8 -J-Duser.language=en -sourcepath "$SRC" -d "$(cygpath -w "$WORK/classes")" \
        "$(cygpath -w "$REPO/src/main/java/dev/unimute/boot/launchchoice/LaunchChoiceWindow.java")" \
        "$(cygpath -w "$WORK/LaunchChoiceWindowProbe.java")" > "$WORK/javac.log" 2>&1; then
    echo "javac 失败：" >&2
    cat "$WORK/javac.log" >&2
    exit 2
fi

CP="$(cygpath -w "$WORK/classes")"

# 无图形环境：带码抛出，不返回默认值。
NO_DISPLAY=$("$JAVA" -Djava.awt.headless=true -Dstdout.encoding=UTF-8 -cp "$CP" LaunchChoiceWindowProbe headless 2>&1)
if grep -q "code=UI_LAUNCH_CHOICE_UNAVAILABLE" <<<"$NO_DISPLAY"; then
    pass "headless：带码 UI_LAUNCH_CHOICE_UNAVAILABLE 抛出（没有返回默认下标）"
else
    fail "headless 没按契约拒绝：$NO_DISPLAY"
fi

# 非 ASCII 行不许上屏。
NON_ASCII=$("$JAVA" -Dstdout.encoding=UTF-8 -cp "$CP" LaunchChoiceWindowProbe ascii 2>&1)
if grep -q "code=UI_EARLY_TEXT_NOT_ASCII" <<<"$NON_ASCII"; then
    pass "非 ASCII 行被闸门拦下（UI_EARLY_TEXT_NOT_ASCII），没有画成方框"
else
    fail "非 ASCII 行没有被拦：${NL}$NON_ASCII"
fi

# 选项数超过内容行数就抛，不按猜的位置高亮。
WRONG_SHAPE=$("$JAVA" -Dstdout.encoding=UTF-8 -cp "$CP" LaunchChoiceWindowProbe shape 2>&1)
if grep -q "内容行只有" <<<"$WRONG_SHAPE"; then
    pass "选项数超过内容行数时抛错，不猜高亮位置"
else
    fail "选项数超过内容行数时没有抛：${NL}$WRONG_SHAPE"
fi

# 排版归窗口：内容行里带着 ' > ' 前缀，当场回模型，不叠两套排版。
LAYOUT_BLEED=$("$JAVA" -Dstdout.encoding=UTF-8 -cp "$CP" LaunchChoiceWindowProbe layout 2>&1)
if grep -q "带着排版" <<<"$LAYOUT_BLEED"; then
    pass "内容行里夹带排版（'> ' 前缀）时抛错——排版只有窗口一个来源"
else
    fail "内容行夹带排版时没有回：${NL}$LAYOUT_BLEED"
fi

# 真实的键 → 下标，三个方向各一条；dump 是「窗上画的那一行」的读者证据。
press_case() {
    local name=$1 script=$2 expected=$3
    local dump="$WORK/dump-$name"
    local out
    out=$("$JAVA" -Dunimute.launchchoice.script="$script" \
            -D"unimute.launchchoice.dump=$(cygpath -w "$dump")" \
            -Dstdout.encoding=UTF-8 -cp "$CP" LaunchChoiceWindowProbe select 2>&1)
    local result
    result=$(sed -n 's/^RESULT=//p' <<<"$out" | tail -1)
    if [ "$result" != "$expected" ]; then
        fail "键序 [$script] 期望 RESULT=$expected，实得 ${result:-空}：$out"
        return
    fi
    local page="$dump/launchchoice-page.txt"
    if [ ! -s "$dump/launchchoice-page.png" ] || [ ! -s "$page" ]; then
        fail "键序 [$script] 出了结果但没有窗口证据（png/txt 缺失）：$out"
        return
    fi
    local painted
    painted=$(sed -n 's/^options: [0-9]* selected=\(-\{0,1\}[0-9]*\).*/\1/p' "$page")
    if [ "$expected" = "-1" ]; then
        # 没做选择：能证的是「窗有内容可看、而交出去的是 -1」——不许把这时的高亮当成玩家的选择。
        pass "键序 [$script] → RESULT=-1（玩家没选），窗上有内容可看但没有任何选项被交出"
        return
    fi
    if [ "$painted" != "$expected" ]; then
        fail "键序 [$script] 窗上画的高亮是 ${painted:-空}，交出去的是 $expected（产物自述与读者视角不一致）"
        return
    fi
    # 读者视角：屏幕上带 ' > ' 前缀的那一行，必须正好是 optionStart + 下标 那一行，且文案是那个选项。
    local start marked
    start=$(sed -n 's/^options: [0-9]* selected=[-0-9]* optionStart=\([0-9]*\).*/\1/p' "$page")
    marked=$(sed -n 's/^row \([0-9]*\):  > .*/\1/p' "$page")
    if [ -z "$marked" ] || [ "$marked" -ne $((start + expected)) ]; then
        fail "键序 [$script] 屏幕上带 ' > ' 的行是 ${marked:-没有}，应为 $((start + expected))（optionStart=$start 下标=$expected）"
        return
    fi
    pass "键序 [$script] → RESULT=$expected，屏幕上第 $marked 行带 ' > ' 且文案来自选项 $expected（png+txt 已留证）"
}

press_case enter "enter" 0
press_case down "down,enter" 1
press_case up "up,enter" 2
press_case cancel "down,cancel" -1

echo
if [ "$FAILED" -eq 0 ]; then
    echo "全部通过（$PASSED 条）"
else
    echo "$FAILED 条失败"
fi
exit "$FAILED"
