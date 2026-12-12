package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.Refusals;
import dev.unimute.host.arbitration.LaunchArbitration;
import dev.unimute.inject.LandingArbitration;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 注入落点冲突的「问玩家」这一步：问一次并落盘 / 复用旧键并留痕 / 无界面拒绝 / strict 不问 / 比不出来直接拒。
 *
 * <p>这一层只回答「该问什么、答了什么、记没记住」；判决行与退出码在 {@code LoaderMain.runHost} 一处产出
 * （`REFUSED` + `refusal LOADER_DEFECT/<码> clause=CLS-005 subject=injection` + `EXIT_REFUSED`），
 * 这里断言的是它拿到的**事实**：码非空、理由非空、且拒绝时**一次询问都没发生**。
 */
class LandingChoiceGateTest {

    private static final String FIRST = "bench.FirstMixin#aGate()V";
    private static final String SECOND = "bench.SecondMixin#zGate()V";

    private static LandingArbitration.Conflict conflict(String fingerprint) {
        return new LandingArbitration.Conflict(
                fingerprint,
                "bench.Host#run()V|INVOKE|Lbench/Sink;mix()V|整方法|ordinal=any|shift=NONE|by=0|opcode=any",
                new LandingArbitration.Side("bench.FirstMixin", "aGate()V", "aaaa"),
                new LandingArbitration.Side("bench.SecondMixin", "zGate()V", "bbbb"),
                "归一化后第 2 条指令不同：前一份是 LDC int 7，这一份是 LDC int 8");
    }

    private static LandingArbitration.Analysis analysisWith(LandingArbitration.Conflict conflict) {
        return new LandingArbitration.Analysis(List.of(conflict), List.of(), Map.of());
    }

    /** 记录被问了几次、每次回答什么。 */
    private static final class Screen implements LaunchChoice {
        private final int answer;
        private int asked;

        Screen(int answer) {
            this.answer = answer;
        }

        @Override
        public int ask(String title, List<String> lines, int optionCount) {
            asked++;
            assertEquals(2, optionCount, "落点冲突只有两个选项：保留哪一边");
            assertTrue(lines.size() >= 2, "正文末尾必须是两行选项");
            return answer;
        }
    }

    @Test
    void asksOncePersistsTheChoiceAndHandsBackTheSurvivor(@TempDir Path dir) {
        Path choices = dir.resolve("conflict-choices.json");
        Screen screen = new Screen(1);

        LandingChoiceGate.Resolved resolved = LandingChoiceGate.resolve(
                analysisWith(conflict("fp-1")), Map.of("bench.FirstMixin", "moda", "bench.SecondMixin", "modb"),
                choices, false, Optional.of(screen));

        assertFalse(resolved.blocked(), "有界面、玩家选了，就不该拦装载: " + resolved.refusalWhy());
        assertEquals(1, screen.asked, "同一处冲突只问一次");
        assertEquals(Map.of("fp-1", SECOND), resolved.choices(), "存活集合必须是玩家选的那一侧");
        assertEquals(Map.of("fp-1", SECOND), LandingChoiceGate.remembered(choices), "选择必须落盘");
        assertTrue(resolved.lines().stream().anyMatch(line -> line.contains("chose=" + SECOND)),
                "玩家面要留痕: " + resolved.lines());
    }

    @Test
    void rememberedChoiceIsReusedWithoutAskingAgain(@TempDir Path dir) {
        Path choices = dir.resolve("conflict-choices.json");
        LandingChoiceGate.resolve(analysisWith(conflict("fp-1")),
                Map.of(), choices, false, Optional.of(new Screen(0)));

        Screen second = new Screen(1);
        LandingChoiceGate.Resolved resolved = LandingChoiceGate.resolve(
                analysisWith(conflict("fp-1")), Map.of(), choices, false, Optional.of(second));

        assertEquals(0, second.asked, "已经选过的冲突不许再问——那是每次启动都重问一遍");
        assertEquals(Map.of("fp-1", FIRST), resolved.choices(), "复用的是上次那一边");
        assertTrue(resolved.lines().stream().anyMatch(line -> line.contains("reused")),
                "复用必须留痕，否则玩家会以为加载器自己替他做了决定: " + resolved.lines());
    }

    @Test
    void staleChoiceIsReportedNotDropped(@TempDir Path dir) {
        Path choices = dir.resolve("conflict-choices.json");
        LandingChoiceGate.resolve(analysisWith(conflict("fp-old")), Map.of(), choices, false,
                Optional.of(new Screen(0)));

        // 本次的冲突换了指纹（制品升级 / 冲突形态变了）：旧键不适用，要打一行，不许静默丢。
        LandingChoiceGate.Resolved resolved = LandingChoiceGate.resolve(
                analysisWith(conflict("fp-new")), Map.of(), choices, false, Optional.of(new Screen(0)));

        assertTrue(resolved.lines().stream().anyMatch(line -> line.contains("stale") && line.contains("fp-old")),
                "旧键必须被点名: " + resolved.lines());
        assertEquals(Map.of("fp-new", FIRST), resolved.choices());
    }

    @Test
    void withoutAScreenWeRefuseInsteadOfPickingForThePlayer(@TempDir Path dir) {
        Screen screen = new Screen(0);

        LandingChoiceGate.Resolved resolved = LandingChoiceGate.resolve(
                analysisWith(conflict("fp-1")), Map.of(), dir.resolve("conflict-choices.json"), false,
                Optional.empty());

        assertTrue(resolved.blocked(), "没有选择界面就不许替玩家挑边");
        assertEquals(LaunchChoice.UNAVAILABLE, resolved.refusalCode().orElseThrow());
        assertTrue(resolved.refusalWhy().contains("没有可用的选择界面") || resolved.refusalWhy().contains("不替玩家挑边"),
                "理由要说清是「问不了玩家」: " + resolved.refusalWhy());
        assertEquals(0, screen.asked, "界面没装上，一次都不该问");
    }

    @Test
    void closedWindowIsARefusalNotAnAssumption(@TempDir Path dir) {
        LandingChoiceGate.Resolved resolved = LandingChoiceGate.resolve(
                analysisWith(conflict("fp-1")), Map.of(), dir.resolve("conflict-choices.json"), false,
                Optional.of(new Screen(-1)));

        assertTrue(resolved.blocked(), "玩家关窗 = 没选，加载器不许当成「保持现状」");
        assertEquals(LaunchChoice.UNAVAILABLE, resolved.refusalCode().orElseThrow());
        assertTrue(resolved.choices().isEmpty(), "没选就不该有存活集合");
    }

    @Test
    void strictRefusesWithoutAsking(@TempDir Path dir) {
        Screen screen = new Screen(0);

        LandingChoiceGate.Resolved resolved = LandingChoiceGate.resolve(
                analysisWith(conflict("fp-1")), Map.of(), dir.resolve("conflict-choices.json"), true,
                Optional.of(screen));

        assertTrue(resolved.blocked(), "严格模式不接受任何未决冲突");
        assertEquals(dev.unimute.failure.LedgerCodes.INJECT_LANDING_CONFLICT, resolved.refusalCode().orElseThrow());
        assertEquals(0, screen.asked, "严格模式不问玩家——问完还带着缺口继续，就不是严格模式了");
    }

    @Test
    void strictRefusalListsEveryConflictWithBothSides(@TempDir Path dir) {
        LandingChoiceGate.Resolved resolved = LandingChoiceGate.resolve(
                new LandingArbitration.Analysis(
                        List.of(conflict("fp-1"), conflict("fp-2")), List.of(), Map.of()),
                Map.of("bench.FirstMixin", "moda", "bench.SecondMixin", "modb"),
                dir.resolve("conflict-choices.json"), true, Optional.of(new Screen(0)));

        String why = resolved.refusalWhy();
        assertEquals(2, why.split("landing=", -1).length - 1,
                "strict 的理由必须逐条列出：冲突几条就有几个 landing=: " + why);
        assertTrue(why.contains("first=moda bench.FirstMixin#aGate()V")
                        && why.contains("second=modb bench.SecondMixin#zGate()V"),
                "每条要写清两侧是谁（模组 + 计划键）: " + why);
        assertTrue(why.contains("LDC int 7"),
                "每条要带 first diff 原文，作者才知道差在哪: " + why);
    }

    @Test
    void uncomputableComparisonRefusesEvenWithAScreen(@TempDir Path dir) {
        Screen screen = new Screen(0);
        LandingArbitration.Analysis broken = new LandingArbitration.Analysis(
                List.of(), List.of(), Map.of("bench.Host#run()V", "载荷里有 invokedynamic，看不到真正执行的代码"));

        LandingChoiceGate.Resolved resolved = LandingChoiceGate.resolve(
                broken, Map.of(), dir.resolve("conflict-choices.json"), false, Optional.of(screen));

        assertTrue(resolved.blocked(), "比不出来是加载器缺陷，问玩家没用");
        assertEquals(Refusals.INJECT_LANDING_COMPARISON_FAILED, resolved.refusalCode().orElseThrow());
        assertTrue(resolved.refusalWhy().contains("invokedynamic"),
                "理由要把「我们看不见什么」原样带出来: " + resolved.refusalWhy());
        assertEquals(0, screen.asked, "判据坏了的时候不该拿问题去消耗玩家");
    }

    /**
     * 落盘文件坏掉时：**硬停**（既有做法：{@code ArbitrationChoices.load} 对非法 JSON 直接抛）。
     *
     * <p>与设计稿里「当作空表」那句不同——实测既有实现是抛，而「不确定时默认拒绝」这条总口径压过前者：
     * 一个读不出来的选择文件说明现场已经不成立，继续装载等于替玩家猜他上次选了什么。
     */
    /** 坏选择文件：带码硬停（不是崩、也不是当空表）。 */
    @Test
    void brokenChoicesFileStopsWithItsCode(@TempDir Path dir) throws java.io.IOException {
        Path choices = dir.resolve("conflict-choices.json");
        java.nio.file.Files.writeString(choices, "{ this is not json");

        LandingChoiceGate.Resolved resolved = LandingChoiceGate.resolve(
                analysisWith(conflict("fp-1")), Map.of(), choices, false, Optional.of(new Screen(0)));

        assertTrue(resolved.blocked(), "读不出来必须停下，不许当成「没有已存选择」继续问");
        assertEquals(dev.unimute.failure.Refusals.LAUNCH_CHOICES_UNREADABLE,
                resolved.refusalCode().orElseThrow(), "要带码，不能走崩溃档");
        assertTrue(resolved.refusalWhy().contains("没有") || resolved.refusalWhy().contains("不写回"),
                "理由要说清旧选择没被覆盖: " + resolved.refusalWhy());
    }

    /** 选项文案必须点到模组与计划键——玩家得知道自己选的是谁的哪一条注入。 */
    @Test
    void questionNamesTheModAndThePlanOnBothSides(@TempDir Path dir) {
        List<String> seen = new ArrayList<>();
        LaunchChoice recording = (title, lines, optionCount) -> {
            seen.addAll(lines);
            return 0;
        };

        LandingChoiceGate.resolve(analysisWith(conflict("fp-1")),
                Map.of("bench.FirstMixin", "moda", "bench.SecondMixin", "modb"), dir.resolve("c.json"), false,
                Optional.of(recording));

        assertTrue(seen.stream().anyMatch(line -> line.contains("moda") && line.contains(FIRST)),
                "选项要写清「哪个模组的哪一条注入」: " + seen);
        assertTrue(seen.stream().anyMatch(line -> line.contains("modb") && line.contains(SECOND)),
                "两侧都要写清: " + seen);
        assertTrue(seen.stream().anyMatch(line -> line.contains("LDC int 7")),
                "正文要带 first diff 原文，玩家才知道差在哪: " + seen);
    }

    /** 落盘文件的位置只有一份拼法：与制品级仲裁写同一个文件。 */
    @Test
    void choicesFileLivesNextToTheModsRoot(@TempDir Path dir) {
        Path modsRoot = dir.resolve("mods");

        assertEquals(dir.resolve("config").resolve("unimute")
                .resolve(LaunchArbitration.CHOICES_FILE).normalize(),
                LandingChoiceGate.choicesFileFor(modsRoot).normalize());
    }
}
