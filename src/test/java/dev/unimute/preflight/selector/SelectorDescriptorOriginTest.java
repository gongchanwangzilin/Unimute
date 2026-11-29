package dev.unimute.preflight.selector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGapCodes;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 同一个选择器写法，出处不同结局不同：裸名在 {@code @Mixin#method} 上是「对着宿主表解析」，
 * 在 {@code @At} 的 {@code args}/{@code kind} 上却是「上游本来就不需要描述符，是我们判不了」。
 *
 * <p>两个码分处的理由是不可互折：{@code args} 与 {@code kind} 在我们这边的解析分支不同，
 * 报表要能分开，修的地方也不同。
 */
final class SelectorDescriptorOriginTest {

    @Test
    void bareNameInMixinAttributeStaysResolvable() {
        SelectorShapes.Decision decision = SelectorShapes.decisionOf("tick", SelectorShapes.Where.MEMBER);

        assertEquals(SelectorShapes.Shape.BARE_NAME, decision.shape());
        assertEquals(SelectorShapes.Disposition.CARRY, decision.disposition());
        assertFalse(decision.gapCode().isPresent(), "宿主解析得到，就不该记缺口");
    }

    @Test
    void bareNameOnAtArgsIsOurDebtNotTheModsFault() {
        SelectorShapes.Decision decision = SelectorShapes.decisionOf("tick", SelectorShapes.Where.AT_ARGS);

        assertEquals(SelectorShapes.Disposition.GAP, decision.disposition());
        assertEquals(
                CapabilityGapCodes.Code.SELECTOR_DESCRIPTOR_UNDECLARED_AT_ARG.code(),
                decision.gapCode().orElseThrow());
    }

    @Test
    void bareNameOnAtKindIsASeparateCode() {
        SelectorShapes.Decision decision = SelectorShapes.decisionOf("tick", SelectorShapes.Where.AT_KIND);

        assertEquals(SelectorShapes.Disposition.GAP, decision.disposition());
        assertEquals(
                CapabilityGapCodes.Code.SELECTOR_DESCRIPTOR_UNDECLARED_AT_KIND.code(),
                decision.gapCode().orElseThrow());
    }

    @Test
    void explicitSelectorNeedsNoGapAtAnyOrigin() {
        for (SelectorShapes.Where where : SelectorShapes.Where.values()) {
            SelectorShapes.Decision decision = SelectorShapes.decisionOf("tick()V", where);
            assertEquals(SelectorShapes.Disposition.CARRY, decision.disposition(), where.name());
        }
    }

    @Test
    void malformedSelectorStaysTheModsFaultAtAnyOrigin() {
        for (SelectorShapes.Where where : SelectorShapes.Where.values()) {
            SelectorShapes.Decision decision = SelectorShapes.decisionOf("tick(", where);
            assertEquals(SelectorShapes.Disposition.REFUSE, decision.disposition(), where.name());
        }
    }

    @Test
    void everyGapDecisionCarriesARegisteredCode() {
        List<String> gaps = new ArrayList<>();
        for (SelectorShapes.Row row : SelectorShapes.rows()) {
            for (SelectorShapes.Where where : SelectorShapes.Where.values()) {
                SelectorShapes.Decision decision = SelectorShapes.decisionOf(row.selector(), where);
                if (decision.disposition() != SelectorShapes.Disposition.GAP) {
                    continue;
                }
                gaps.add(decision.gapCode().orElseThrow(() -> new AssertionError(
                        "缺口没有码，报表里会被归进「其它」：" + row.selector() + " @" + where)));
            }
        }
        assertFalse(gaps.isEmpty(), "一条缺口都没扫到，说明这条判据的输入是空的");
        assertTrue(CapabilityGapCodes.all().containsAll(gaps), "落账的码必须是登记表里的码");
    }
}
