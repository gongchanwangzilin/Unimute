package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 台账 detail 的拼装格式：带标签与不带标签两种结局都不许多出空白。
 *
 * <p>此前七个调用点各自写 {@code clauseTag(code) + " " + detail}，于是「没有条款适用」的行也会多一个
 * 前导空格——判决不变、字符串变了，下游任何字符串比较都会因为一个空格而失败，而且没人能解释为什么。
 */
class LedgerDetailFormatTest {

    private static final String DETAIL = "成员 class_3727#getHeldItem 在目标类的成员表里找不到";

    @Test
    void taggedCodePrefixesClauseAndKeepsDetailIntact() {
        String row = InjectionEngine.tagged(LedgerCodes.TARGET_CLASS_ABSENT, DETAIL);

        assertEquals("[CLS-005] " + DETAIL, row);
        assertTrue(row.endsWith(DETAIL), "标签只许加在最前面，detail 一个字符都不许动");
    }

    @Test
    void untaggedCodeLeavesDetailUntouched() {
        String row = InjectionEngine.tagged(LedgerCodes.SELECTOR_SHAPE_UNIMPLEMENTED, DETAIL);

        assertEquals(DETAIL, row, "没有条款适用时就是原文，不补空格、不补占位");
        assertEquals(DETAIL.charAt(0), row.charAt(0), "首字符必须是 detail 的首字符");
        assertFalse(Character.isWhitespace(row.charAt(0)), "不带标签的行不许以空白开头");
    }

    @Test
    void everyMappedCodeProducesNoLeadingWhitespace() {
        for (String code : new String[] {
                LedgerCodes.TARGET_CLASS_ABSENT,
                LedgerCodes.TARGET_MEMBER_UNRESOLVED,
                LedgerCodes.TARGET_MEMBER_AMBIGUOUS,
                LedgerCodes.TARGET_OVERRIDE_AMBIGUOUS,
                LedgerCodes.SHADOW_MEMBER_ABSENT,
                LedgerCodes.INJECT_PLAN_UNRESOLVED_AT_ARBITRATION,
                LedgerCodes.SELECTOR_SHAPE_UNIMPLEMENTED }) {
            String row = InjectionEngine.tagged(code, DETAIL);
            assertFalse(Character.isWhitespace(row.charAt(0)), "行首不许是空白：" + code);
            assertFalse(row.contains("  "), "标签与 detail 之间只许一个空格：" + code);
        }
    }
}
