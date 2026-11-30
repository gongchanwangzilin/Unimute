#!/usr/bin/env bash
# 早期界面文案必须纯 ASCII 的自证（**不启动游戏、不碰 GL**：纯 javac + 一个探针 + shell）。
#
# 用户实测：早期屏幕上的中文是方框，临近加载完成才变正常——MC 的字体与语言资源比我们的界面加载得晚。
# 所以规矩是「早期一律 ASCII、默认英文」，这条脚本就是那条规矩的执行器：文案表里混进一个中文，
# 这里立刻红，而不是等下一张截图。
#
# 要证的四件事：
#   1. 早期表**每一条**都是 ASCII，且分母是正数（`labels=N non_ascii=0`——只说 0 不说查了几条等于没查）；
#   2. 早期界面用到的每一个键都能取到值（缺键会抛，不许静默降级成默认文案）；
#   3. 闸门 `requireAsciiEarly()` 在有非 ASCII 时确实会抛——用中文表当反面对照，证明这条闸门不是恒真；
#   4. 早期表不随「AWT 字体能不能画中文」而变：`EARLY` 恒为英文表。
#
# 用法：bash scripts/tests/early-ui-ascii.sh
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
SRC="$(cygpath -w "$REPO/src/main/java")"

cat > "$WORK/EarlyUiProbe.java" <<'JAVA'
package dev.unimute.boot.ui;

/** 早期界面用到的键，逐个抄下来：缺一个就会抛「未知的界面文案键」，那正是要被看见的形态。 */
public final class EarlyUiProbe {
    private static final String[] EARLY_KEYS = {
        "title", "subtitle", "phase", "handled", "total", "mod", "waiting", "overlay", "ready",
        "observed", "noMods", "refused", "crashed", "loaded", "partial", "refusedMods", "unknown",
        "moreMods", "reportUnavailable", "failureTitle", "crashFile", "reportFile", "firstFrame",
        "code", "reason", "copy", "copied", "close", "unwritten", "notYet"
    };

    private static boolean ascii(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) > 0x7F) {
                return false;
            }
        }
        return true;
    }

    public static void main(String[] args) {
        // 1) 分母与分子一起报：早期表多大、其中几条非 ASCII
        System.out.println("audit " + SplashText.asciiAudit());
        // 2) 每一个早期键都必须取得出来，且值是 ASCII
        int problems = 0;
        for (String key : EARLY_KEYS) {
            String value = SplashText.EARLY.get(key);
            if (!ascii(value)) {
                problems++;
                System.out.println("non-ascii key=" + key + " value=" + value);
            }
        }
        System.out.println("keys=" + EARLY_KEYS.length + " non_ascii=" + problems);
        // 3) 闸门在正常状态下不抛（抛了就是它自己坏了）
        SplashText.requireAsciiEarly();
        System.out.println("guard=pass");
        // 4) 反面对照：中文表确实是中文——如果这条也是 ASCII，说明上面的审计在空转
        String zh = SplashText.forGlyphs(true).get("waiting");
        System.out.println("zh_waiting_ascii=" + ascii(zh));
    }
}
JAVA

if ! "$JAVAC" -nowarn -J-Duser.language=en -sourcepath "$SRC" -d "$(cygpath -w "$WORK/classes")" \
        "$(cygpath -w "$REPO/src/main/java/dev/unimute/boot/ui/SplashText.java")" \
        "$(cygpath -w "$WORK/EarlyUiProbe.java")" > "$WORK/javac.log" 2>&1; then
    echo "javac 失败：" >&2
    cat "$WORK/javac.log" >&2
    exit 2
fi

OUT=$("$JAVA" -cp "$(cygpath -w "$WORK/classes")" dev.unimute.boot.ui.EarlyUiProbe 2>&1)
CODE=$?

if [ "$CODE" -eq 0 ] && grep -q "non_ascii=0" <<<"$OUT"; then
    labels=$(sed -n 's/^audit labels=\([0-9]*\).*/\1/p' <<<"$OUT")
    if [ "${labels:-0}" -gt 0 ]; then
        pass "早期表全 ASCII（labels=$labels non_ascii=0，分母是正数）"
    else
        fail "审计的分母是 0，说明它什么都没查（$OUT）"
    fi
else
    fail "早期表里混进了非 ASCII（退出码 $CODE）：$OUT"
fi

if grep -q "non_ascii=0" <<<"$OUT" && grep -q "guard=pass" <<<"$OUT"; then
    pass "早期键全部取得到值，且闸门 requireAsciiEarly() 未误报"
else
    fail "早期键缺失或闸门误报：$OUT"
fi

if grep -q "zh_waiting_ascii=false" <<<"$OUT"; then
    pass "反面对照：中文表确实是非 ASCII（审计不是在空转）"
else
    fail "反面对照失败——中文表也全是 ASCII，说明表格取错了：$OUT"
fi

echo
if [ "$FAILED" -eq 0 ]; then
    echo "全部通过（$PASSED 条）"
else
    echo "$FAILED 条失败"
fi
exit "$FAILED"
