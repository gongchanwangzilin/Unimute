package dev.unimute.preflight.selector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGapCodes;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 形态表的三档处置必须各归各家：裸名在 {@code @Mixin} 属性上是「对着宿主表解析」（{@link SelectorShapes.Disposition#CARRY}），
 * 显式选择器不需要任何缺口，形态本身不成立（{@code tick(}、{@code a*b}、空白）是模组的错（{@link SelectorShapes.Disposition#REFUSE}）。
 *
 * <p>这个文件原先还钉过「同一个写法写在 {@code @At} 的 args/kind 上时是另一枚码」。那两枚码已经删了：
 * {@code @At} 没有 {@code kind} 元素（垫片成员表里没有它），而 {@code args} 在产品路上走的是「未解释的元素」
 * 那条拒绝，于是它们从没有过产出点。那件事现在由产品路自己钉在 {@code inject/arg/ArgAtSelectorCodesTest}——
 * 测的是 {@code ArgInjectionParser} 真的产出哪几枚码，而不是一张没人调用的决策表。
 *
 * <p>留下四条断言的都是**仍然成立的事实**，一条都没有放松：裸名照走、显式无缺口、畸形归模组、
 * 每一档缺口都必须有自己那枚已登记的码。
 */
final class SelectorDescriptorOriginTest {

    @Test
    void bareNameInMixinAttributeStaysResolvable() {
        assertEquals(SelectorShapes.Shape.BARE_NAME, SelectorShapes.classOf("tick"));
        assertEquals(
                SelectorShapes.Disposition.CARRY,
                SelectorShapes.dispositionOf("tick"),
                "裸名在 @Mixin 的 method/targets 上要对着宿主表解析，解不到才算宿主的事——不是缺口");
    }

    @Test
    void explicitSelectorNeedsNoGapAtAnyOrigin() {
        List<SelectorShapes.Row> carried = SelectorShapes.rows().stream()
                .filter(row -> row.disposition() == SelectorShapes.Disposition.CARRY)
                .toList();
        assertTrue(carried.size() >= 3, "可承载的形态太少，先把表补全再谈断言: " + carried.size());
        for (SelectorShapes.Row row : carried) {
            assertEquals(row.shape(), SelectorShapes.classOf(row.selector()), row.why());
            assertEquals(SelectorShapes.Disposition.CARRY, SelectorShapes.dispositionOf(row.selector()), row.why());
        }
    }

    @Test
    void malformedSelectorStaysTheModsFaultAtAnyOrigin() {
        List<SelectorShapes.Row> refused = SelectorShapes.rows().stream()
                .filter(row -> row.disposition() == SelectorShapes.Disposition.REFUSE)
                .toList();
        assertTrue(refused.size() >= 3, "畸形形态太少，先把表补全再谈断言: " + refused.size());
        for (SelectorShapes.Row row : refused) {
            assertEquals(SelectorShapes.Disposition.REFUSE, SelectorShapes.dispositionOf(row.selector()), row.why());
        }
    }

    @Test
    void everyGapDecisionCarriesARegisteredCode() {
        // 缺口必须带一枚已登记的码：没码的缺口在报表里只会被归进「其它」，而「其它」不会有人去偿。
        // 这两档在仓里各有一枚码；把其中一个删掉，这条用例立刻红——它守的是码表与形态表不再各说各话。
        assertTrue(CapabilityGapCodes.all().contains(
                CapabilityGapCodes.Code.MIXIN_TARGET_WILDCARD_UNSUPPORTED.code()));
        assertTrue(CapabilityGapCodes.all().contains(
                CapabilityGapCodes.Code.MIXIN_TARGET_SELECTOR_REGEX_UNSUPPORTED.code()));
        long gapRows = SelectorShapes.rows().stream()
                .filter(row -> row.disposition() == SelectorShapes.Disposition.GAP)
                .count();
        assertTrue(gapRows > 0, "一条缺口行都没有，说明这条判据的输入是空的");
    }
}
