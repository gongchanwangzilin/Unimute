#!/usr/bin/env bash
# 启动屏「本次启动说明」那一格的数据自证（**不启动游戏、不碰 GL**：纯 javac + 一个探针 + shell）。
#
# 这一格的契约只有一句：**盘上那份说明的四种形态必须分得开**。所以这里逐档要证：
#   absent     —— 宿主没写这个文件（没走到那一步 / 宿主比界面旧），原因必须说出来；
#   empty      —— 文件在但一行有效内容都没有 = 写方缺陷，**不许**显示成「0 条」；
#   present    —— 有行，按原样给出，行序不变，空行被剔掉；
#   unreadable —— 文件在但读不出来（这里用非法 UTF-8 字节真实触发 MalformedInputException）。
#
# 另证两条不许：非错误档**不许**往台账里写码（否则「没写」会被读成「读坏了」）；present 时第一行必须就是
# 盘上第一行（读者视角：屏上那一行从哪来，这里就得是哪里来的）。
#
# 用法：bash scripts/tests/splash-arbitration.sh
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
JAVA_HOME=${JAVA_HOME:-/d/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d}
JAVAC="$JAVA_HOME/bin/javac"
JAVA="$JAVA_HOME/bin/java"
WORK=$(mktemp -d)
cleanup() { rm -rf "$WORK"; }
trap cleanup EXIT

[ -x "$JAVAC" ] || { echo "找不到 javac: $JAVAC（用 JAVA_HOME 指一个 JDK）" >&2; exit 2; }

mkdir -p "$WORK/src/dev/unimute/boot/ui" "$WORK/out"

cat > "$WORK/src/dev/unimute/boot/ui/SplashArbitrationProbe.java" <<'JAVA'
package dev.unimute.boot.ui;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** 说明格探针：只走包内 `read`，四条路各证一次。内容用一眼假的样例，不当任何真实判定。 */
public final class SplashArbitrationProbe {

    private static int failed;
    private static int passed;

    public static void main(String[] args) throws IOException {
        Path dir = Path.of(args[0]);
        Path file = dir.resolve(SplashArbitration.SUMMARY_FILE);

        // 1. absent：文件不存在
        Files.deleteIfExists(file);
        List<String> sink = new ArrayList<>();
        SplashArbitration.Snapshot absent = SplashArbitration.read(dir, sink::add);
        check("absent 状态", absent.status() == SplashArbitration.Status.ABSENT, absent.status().toString());
        check("absent 说了原因", !absent.reason().isEmpty(), absent.reason());
        check("absent 不写台账码", sink.isEmpty(), String.join("|", sink));
        check("absent 不带行", absent.lines().isEmpty() && !absent.available(), "");

        // 2. empty：只有空白行
        Files.writeString(file, "\n   \n\n", StandardCharsets.UTF_8);
        sink.clear();
        SplashArbitration.Snapshot empty = SplashArbitration.read(dir, sink::add);
        check("empty 状态", empty.status() == SplashArbitration.Status.EMPTY, empty.status().toString());
        check("empty 说了是写方缺陷", empty.reason().contains("空"), empty.reason());
        check("empty 不折成有内容", empty.lines().isEmpty() && !empty.available(), "");
        // 空文件是**写方缺陷**，它的码已在码表里（UI_ARBITRATION_SUMMARY_EMPTY），所以这里必须见到产出点：
        // 「登记了却从不产出」与「产出了却没登记」是同一个病，只是从哪一侧看。
        check("empty 台账里落了一行带码记录", sink.size() == 1 && sink.get(0).contains("code="),
                String.join("|", sink));
        check("empty 的码是 UI_ARBITRATION_SUMMARY_EMPTY",
                sink.size() == 1 && sink.get(0).contains("UI_ARBITRATION_SUMMARY_EMPTY"), String.join("|", sink));

        // 3. present：三行内容 + 一个空行
        Files.writeString(file, "1. [warning] overlapping family example-x\n   what: sample\n\n   why:  sample\n",
                StandardCharsets.UTF_8);
        sink.clear();
        SplashArbitration.Snapshot present = SplashArbitration.read(dir, sink::add);
        check("present 状态", present.status() == SplashArbitration.Status.PRESENT, present.status().toString());
        check("present 行数=3（空行剔掉）", present.lines().size() == 3, String.join("|", present.lines()));
        check("present 第一行即盘上第一行",
                present.lines().get(0).equals("1. [warning] overlapping family example-x"),
                present.lines().get(0));
        check("present 不写台账码", sink.isEmpty(), String.join("|", sink));
        check("present 原因为空", present.reason().isEmpty(), present.reason());

        // 4. unreadable：非法 UTF-8 字节（真实的 MalformedInputException 路径）
        Files.write(file, new byte[] {(byte) 0xFF, (byte) 0xFE, (byte) 0xC3, 0x28});
        sink.clear();
        SplashArbitration.Snapshot broken = SplashArbitration.read(dir, sink::add);
        check("unreadable 状态", broken.status() == SplashArbitration.Status.UNREADABLE, broken.status().toString());
        check("unreadable 说清是哪个文件", broken.reason().contains(SplashArbitration.SUMMARY_FILE),
                broken.reason());
        check("unreadable 台账里落了一行带码记录", sink.size() == 1 && sink.get(0).contains("code="),
                String.join("|", sink));
        // 与加载报告那份分开统计：读的是裁决摘要，就用摘要自己的码。
        check("unreadable 的码是 UI_ARBITRATION_SUMMARY_UNREADABLE",
                sink.size() == 1 && sink.get(0).contains("UI_ARBITRATION_SUMMARY_UNREADABLE"), String.join("|", sink));

        System.out.println("PASSED=" + passed + " FAILED=" + failed);
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void check(String name, boolean ok, String evidence) {
        if (ok) {
            passed++;
            System.out.println("PASS  " + name);
        } else {
            failed++;
            System.out.println("FAIL  " + name + " — " + evidence);
        }
    }
}
JAVA

# 输出目录也要转成 Windows 形式：Git Bash 的 /tmp 与 javac 眼里的 /tmp 不是一个地方
# （实测第一次跑就撞上「编译成功但 ClassNotFoundException」——类写到了别处）。
OUT=$(cygpath -w "$WORK/out")
if ! "$JAVAC" -encoding UTF-8 -d "$OUT" -sourcepath "$(cygpath -w "$REPO/src/main/java")" \
        "$(cygpath -w "$REPO/src/main/java/dev/unimute/boot/ui/SplashArbitration.java")" \
        "$(cygpath -w "$WORK/src/dev/unimute/boot/ui/SplashArbitrationProbe.java")"; then
    echo "FAIL  编译（SplashArbitration + 探针）" >&2
    exit 1
fi

mkdir -p "$WORK/game"
"$JAVA" -Dstdout.encoding=UTF-8 -cp "$OUT" dev.unimute.boot.ui.SplashArbitrationProbe \
        "$(cygpath -w "$WORK/game")"
