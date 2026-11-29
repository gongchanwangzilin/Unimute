package dev.unimute.preflight.selector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 选择器形态表逐行对拍：表里每一行都要同时对上**形态**与**处置**。
 *
 * <p>这张表存在的理由是漂移已经发生过两次，而且都发生在两步之间（解析说合法、消费方说畸形）。
 * 所以这一组用例做三件事：逐行比{@code 形态 + 处置}；断言表**没有被悄悄缩小**（行数下限）；
 * 断言每个 {@link SelectorShapes.Shape} 至少有一行（新增形态却不加行 = 新形态没有任何Expectation）。
 */
class SelectorShapesTest {

    /** 表至少这么多行；掉下来说明有人在删行而不是改行。 */
    private static final int MINIMUM_ROWS = 15;

    @Test
    void everyRowAgreesOnBothShapeAndDisposition() {
        for (SelectorShapes.Row row : SelectorShapes.rows()) {
            assertEquals(
                    row.shape(),
                    SelectorShapes.classOf(row.selector()),
                    "形态与表不一致: \"" + row.selector() + "\" —— " + row.why());
            assertEquals(
                    row.disposition(),
                    SelectorShapes.dispositionOf(row.selector()),
                    "处置与表不一致: \"" + row.selector() + "\" —— " + row.why());
        }
        assertTrue(
                SelectorShapes.rows().size() >= MINIMUM_ROWS,
                "形态表只剩 " + SelectorShapes.rows().size() + " 行（下限 " + MINIMUM_ROWS + "）：删行等于把判定范围悄悄缩小");
    }

    @Test
    void everyShapeAppearsInTheTable() {
        Set<SelectorShapes.Shape> covered = EnumSet.noneOf(SelectorShapes.Shape.class);
        for (SelectorShapes.Row row : SelectorShapes.rows()) {
            covered.add(row.shape());
        }
        assertEquals(
                EnumSet.allOf(SelectorShapes.Shape.class),
                covered,
                "有形态没有任何一行覆盖：加形态时必须同时给一行期望，否则它没有任何判据");
    }

    @Test
    void quantifiersStayDistinctAndBareQuantifierIsNotMalformed() {
        SelectorResolver.Parsed.Wildcard any = assertInstanceOf(
                SelectorResolver.Parsed.Wildcard.class, SelectorResolver.parse("method_18099*"));
        assertEquals("method_18099", any.prefix());
        assertEquals(SelectorResolver.Quantifier.ANY, any.quantifier());

        SelectorResolver.Parsed.Wildcard plus = assertInstanceOf(
                SelectorResolver.Parsed.Wildcard.class, SelectorResolver.parse("method_18099+"));
        assertEquals(SelectorResolver.Quantifier.PLUS, plus.quantifier());

        SelectorResolver.Parsed.Wildcard bareStar =
                assertInstanceOf(SelectorResolver.Parsed.Wildcard.class, SelectorResolver.parse("*"));
        assertEquals("", bareStar.prefix(), "裸 * 的前缀就是空串：上游 * 的含义是「全部方法」，不是缺了名字");
        assertEquals(SelectorResolver.Quantifier.ANY, bareStar.quantifier());

        SelectorResolver.Parsed.Wildcard barePlus =
                assertInstanceOf(SelectorResolver.Parsed.Wildcard.class, SelectorResolver.parse("+"));
        assertEquals(SelectorResolver.Quantifier.PLUS, barePlus.quantifier());

        assertInstanceOf(
                SelectorResolver.Parsed.Malformed.class,
                SelectorResolver.parse("a*b"),
                "量词只在末尾成立：中间的 * 不是通配，这一条必须留在畸形里");
    }

    @Test
    void wildcardAndRegexAreOurGapWhileMalformedIsTheModsDefect() {
        for (String selector : new String[] {"*", "+", "method_18099*", "method_18099+", "/get.*/"}) {
            assertEquals(
                    SelectorShapes.Disposition.GAP,
                    SelectorShapes.dispositionOf(selector),
                    "「我们不解释这种形态」记缺口、继续加载，不许硬拒: " + selector);
        }
        for (String selector : new String[] {"tick(", "a*b", "   "}) {
            assertEquals(
                    SelectorShapes.Disposition.REFUSE,
                    SelectorShapes.dispositionOf(selector),
                    "形态本身不成立才硬拒: " + selector);
        }
    }
}
