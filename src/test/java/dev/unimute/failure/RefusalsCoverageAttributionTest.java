package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 「视野完整」是唯一能让「宿主里没有某物」这句否定成立的凭据——这条用例验它真的进了归因。
 *
 * <p>缺陷形态（实测踩到）：产出点调用 {@link Refusals#capabilityGap} 的重载时把 {@link ViewEvidence} 传进来，
 * {@code view.complete()} 为真，而归因仍按「视野没表态」回答。后果不是显示难看：我们把模组写错这件事
 * 记成了自己的债，报表里「模组的事」凭空少一截、我们的债凭空多一截，读的人看不出是谁的错。
 *
 * <p>两条用例唯一变量就是 {@code view.complete()}：完整的必须落到模组那一栏，不完整的必须落到我们这一栏
 * 并换码留痕。**只做一条等于把判据钉成常量**——另一条分支就从没被走过。
 */
class RefusalsCoverageAttributionTest {

    private static final String CODE = CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_UNRESOLVED.code();

    @Test
    void completeViewAttributesTheDenialToTheMod() {
        LoadRefusal refusal = Refusals.capabilityGap(
                "preflight", "成员名必须能定位到目标类上的一个成员", "CLS-005", CODE, "probe:Example#tick",
                "目标类存在、索引完整，而这个成员名在该类上不存在", completeView());

        assertEquals(CODE, refusal.code(), "视野完整时不许换码：换码等于把模组的事改记成我们的债");
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind(), "视野完整时这条否定必须记在模组头上");
        assertTrue(
                refusal.detail().indexOf("degraded-from=") < 0,
                "视野完整时不该出现降级留痕，出现了说明它根本没走完整那条分支");
    }

    @Test
    void incompleteViewFallsBackToOurDebtWithTheCounterpartCode() {
        LoadRefusal refusal = Refusals.capabilityGap(
                "preflight", "成员名必须能定位到目标类上的一个成员", "CLS-005", CODE, "probe:Example#tick",
                "目标类存在、索引完整，而这个成员名在该类上不存在", incompleteView());

        String counterpart = AttributionTable.counterpartOf(CODE).orElseThrow();
        assertEquals(counterpart, refusal.code(), "视野不全时必须换成对侧码：同一个码改归因会印出半状态桶");
        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind(), "视野不全时只许记我们没证，不许记模组有罪");
        assertTrue(
                refusal.detail().contains("degraded-from=" + CODE),
                "降级必须在 detail 里留 origin 码，否则报表两侧对不上");
    }

    /** 视野完整＋并进了库 jar：这是「目标真的不存在」能出口的最低条件。 */
    private static ViewEvidence completeView() {
        return new ViewEvidence(ViewEvidence.Completeness.COMPLETE, 3, "client-jar+libraries");
    }

    /** 同一份索引、只是没表态完整：唯一变量。 */
    private static ViewEvidence incompleteView() {
        return new ViewEvidence(ViewEvidence.Completeness.INCOMPLETE, 3, "client-jar+libraries");
    }
}
