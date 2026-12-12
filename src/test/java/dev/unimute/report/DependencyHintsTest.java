package dev.unimute.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 依赖提示的用例只判一句话：<b>缺哪个、要求什么、我们提供什么</b>三样必须同时出现，
 * 且「我们读不了这个范围」不许写成「版本不满足」。
 */
class DependencyHintsTest {

    @Test
    void aMissingPrerequisiteNamesAllThreeFacts() {
        DependencyHints.Hint hint = DependencyHints.hint(new DependencyHints.Request(
                "create", "flywheel", DependencyHints.Kind.MISSING, "[0.6.9,)", ""));
        assertEquals(
                "模组 create 需要前置 flywheel（要求 [0.6.9,)）：这个前置没有装（加载器这边提供的是 没有这件）。"
                        + "下一步：把 flywheel 装进 mods 目录（要求 [0.6.9,)）；没有它这件模组这次不会加载。"
                        + "（码 DEPENDENCY_MISSING）",
                hint.line(),
                "缺哪个、要求什么、我们有什么，三样一句话说清");
    }

    @Test
    void aRangeMismatchShowsTheVersionWeActuallyHave() {
        DependencyHints.Hint hint = DependencyHints.hint(new DependencyHints.Request(
                "a", "b", DependencyHints.Kind.RANGE_UNSATISFIED, "[2.0,)", "1.9.0"));
        assertTrue(hint.line().contains("装了，但版本不在它要求的范围里"), hint.line());
        assertTrue(hint.line().contains("（加载器这边提供的是 1.9.0）"), "玩家要知道我们手里是哪个版本");
        assertTrue(hint.line().contains("换成 [2.0,) 以内的版本"), "动作要能直接执行");
    }

    @Test
    void anUnreadableRangeIsOurDebtNotTheModFault() {
        DependencyHints.Hint hint = DependencyHints.hint(new DependencyHints.Request(
                "a", "b", DependencyHints.Kind.RANGE_UNPARSEABLE, "1.2.3-vegas", ""));
        assertEquals("DEPENDENCY_UNRESOLVABLE", hint.code(), "读不懂是我们的债，用另一枚码");
        assertTrue(hint.line().contains("不是模组写错，也不是你装错了"), "归因不许翻向模组: " + hint.line());
    }

    @Test
    void anUndeclaredCycleSaysSoInsteadOfInventingARange() {
        DependencyHints.Hint hint = DependencyHints.hint(new DependencyHints.Request(
                "a", "b", DependencyHints.Kind.CYCLE, "", ""));
        assertEquals("未声明（任意版本）", hint.requiredRange(), "没写范围就如实说没写，不编一个");
        assertEquals("DEPENDENCY_CYCLE", hint.code());
        assertTrue(hint.line().contains("环：a ↔ b"), "环要画出来: " + hint.line());
    }

    @Test
    void thePageListsOneLinePerHintOrSaysAllSatisfied() {
        assertTrue(DependencyHints.text(List.of()).contains("所有声明的前置都满足"), "空列表要说「都满足」，不是一片空白");
        String text = DependencyHints.text(DependencyHints.hints(List.of(
                new DependencyHints.Request("a", "b", DependencyHints.Kind.MISSING, "[1.0,)", ""),
                new DependencyHints.Request("c", "d", DependencyHints.Kind.MISSING, "[1.0,)", ""))));
        assertTrue(text.contains("模组 a 需要前置 b"), text);
        assertTrue(text.contains("模组 c 需要前置 d"), text);
    }
}
