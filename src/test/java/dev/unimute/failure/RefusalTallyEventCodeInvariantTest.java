package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 事件码与拒绝码是两张表，{@link RefusalTally} 只收后者。
 *
 * <p>为什么这条要落成不变式而不是注释：事件码进统计会把通过率的分母判死——一件制品因为「库 jar 被跳过」
 * 而进拒绝桶，玩家看到的是「这个模组被拒了」，而它其实跑起来了。判据放在入口，错账就无处可写。
 *
 * <p>两个方向各一条：事件码必须被拒；普通缺口码必须照旧进桶、且计数正确。只有一条时，这个判据可能是常量。
 */
class RefusalTallyEventCodeInvariantTest {

    private static final String INVARIANT = "事件码只进事件计数，不进拒绝统计";

    @Test
    void eventCodeIsRefusedAtTheTallyEntry() {
        String eventCode = EventCodes.LIBRARY_ARTIFACT_SKIPPED;
        LoadRefusal asRefusal = Refusals.refuse(new FailureClassifier.Draft(
                eventCode,
                "examplemod",
                "CLS-006",
                "库 jar 没有描述符，按库跳过而不是按模组拒绝；它是事件码，不该出现在拒绝统计里",
                new Attribution.SingleModArtifact(
                        "examplemod", "artifact-scan", List.of("META-INF/absent"))));

        IllegalStateException thrown = assertThrows(
                IllegalStateException.class,
                () -> RefusalTally.of(List.of(asRefusal)),
                "事件码落进拒绝统计必须立刻抛，不许静默计进某个桶");
        assertTrue(thrown.getMessage().contains(eventCode), "抛出的消息必须点名那个码: " + thrown.getMessage());
        assertTrue(thrown.getMessage().contains("examplemod"), "抛出的消息必须点名制品: " + thrown.getMessage());
    }

    @Test
    void capabilityGapCodeStillLandsInItsBucket() {
        String gapCode = CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_UNRESOLVED.code();
        LoadRefusal gap = Refusals.capabilityGap(
                "mixin-preflight",
                INVARIANT,
                "CLS-005",
                gapCode,
                "examplemod",
                "目标成员在宿主索引里不存在，证据不足时归我方债而不是记到模组头上");

        RefusalTally tally = RefusalTally.of(List.of(gap));

        assertFalse(EventCodes.isEventCode(gapCode), "这条用例的前提是该码不是事件码");
        assertEquals(1, tally.count(RefusalTally.Bucket.CAPABILITY_GAP), "普通缺口码照旧进缺口桶");
        assertEquals(1, tally.total(), "一条记录只计一次");
    }
}
