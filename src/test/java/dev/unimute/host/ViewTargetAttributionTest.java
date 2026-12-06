package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.ViewEvidence;
import dev.unimute.preflight.InjectionTargetRegistry.Resolution;
import dev.unimute.preflight.host.HostClassView;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 宿主类视图产出的两条否定码（{@code MIXIN_TARGET_CLASS_UNRESOLVED} / {@code MIXIN_TARGET_MEMBER_UNRESOLVED}）
 * 记谁的债，必须由 {@link ViewEvidence} 决定——这是「视野完整」作为唯一凭据的落实点。
 *
 * <p>缺陷形态（本类存在的原因）：{@code ViewTargetRegistry} 的 {@code unresolved(...)} 走的是不带证据的重载，
 * 等于「我们没表态」，于是这两条码即使在我们看全了的时候也被降成对侧码。后果不是标签难看：模组把目标类写错
 * 这件事从报表里消失，只剩我们凭空多出来的债，读的人看不出是谁的错。
 *
 * <p><b>两条用例的唯一变量就是证据的完整度</b>：完整必须留原码并按模组记，不完整必须换码并按我方记、
 * 且在 detail 里留 {@code degraded-from=}。只做一条等于把判据钉成常量——另一条分支从没被走过。
 */
class ViewTargetAttributionTest {

    private static final String TARGET_CLASS = "net.minecraft.class_310";
    private static final String MEMBER = "tick()V";

    private static final String CLASS_CODE = CapabilityGapCodes.Code.MIXIN_TARGET_CLASS_UNRESOLVED.code();
    private static final String MEMBER_CODE = CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_UNRESOLVED.code();

    @Test
    void completeViewKeepsTheAbsentClassCodeAndBlamesTheMod() {
        LoadRefusal refusal = refusalOf(viewWithoutTheClass(), completeView(), TARGET_CLASS, MEMBER);

        assertEquals(CLASS_CODE, refusal.code(), "视野完整时不许换码：换码等于把模组写错改记成我们的债");
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind(), "视野完整时「这个类不存在」必须记在模组头上");
        assertTrue(refusal.detail().indexOf("degraded-from=") < 0,
                "视野完整时不该出现降级留痕，出现了说明它根本没走完整那条分支: " + refusal.detail());
    }

    @Test
    void incompleteViewFallsBackToOurDebtWithTheCounterpartCode() {
        LoadRefusal refusal = refusalOf(viewWithoutTheClass(), incompleteView(), TARGET_CLASS, MEMBER);

        assertEquals(CapabilityGapCodes.Code.MIXIN_TARGET_COVERAGE_UNPROVEN.code(), refusal.code(),
                "视野不全时必须换成对侧码：同一个码改单条归因会印出半状态桶");
        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind(), "视野不全时只许记我们没证");
        assertNotEquals(FailureKind.MOD_DEFECT, refusal.kind(), "视野不全时不许记模组有罪");
        assertTrue(refusal.detail().contains("degraded-from=" + CLASS_CODE),
                "降级必须在 detail 里留原码，否则报表两侧对不上: " + refusal.detail());
    }

    @Test
    void completeViewKeepsTheAbsentMemberCodeAndBlamesTheMod() {
        LoadRefusal refusal = refusalOf(viewWithoutTheMember(), completeView(), TARGET_CLASS, MEMBER);

        assertEquals(MEMBER_CODE, refusal.code(), "视野完整时成员级的否定同样留原码");
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind(), "类在、成员不在且索引完整，是模组写错了成员");
    }

    @Test
    void incompleteViewFallsBackToTheMemberCounterpart() {
        LoadRefusal refusal = refusalOf(viewWithoutTheMember(), incompleteView(), TARGET_CLASS, MEMBER);

        assertEquals(CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_NOT_PROVEN.code(), refusal.code(),
                "成员链没探查到时只许记我方未证");
        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind(), "视野不全时不许记模组有罪");
        assertTrue(refusal.detail().contains("degraded-from=" + MEMBER_CODE),
                "降级必须留原码: " + refusal.detail());
    }

    /**
     * 「我们答不了」这一档有专用码：类级 {@code MIXIN_TARGET_COVERAGE_UNPROVEN}，
     * 此前临时借的 {@code MIXIN_TARGET_INHERITED_UNSUPPORTED} 说的是「继承形态我们不支持」，归因方向相反。
     */
    @Test
    void uncoveredClassUsesItsOwnCodeInsteadOfTheInheritanceOne() {
        LoadRefusal refusal = refusalOf(uncoveredView(), completeView(), TARGET_CLASS, MEMBER);

        assertEquals(CapabilityGapCodes.Code.MIXIN_TARGET_COVERAGE_UNPROVEN.code(), refusal.code(),
                "「没覆盖到」必须用自己的码");
        assertNotEquals(CapabilityGapCodes.Code.MIXIN_TARGET_INHERITED_UNSUPPORTED.code(), refusal.code(),
                "借继承那一档的码会把「视野没到」数成「继承不支持」");
        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind(),
                "没覆盖到的判定与视野证据无关：它本来就只说我们没看到，不许记模组有罪");
    }

    private static LoadRefusal refusalOf(
            HostClassView view, ViewEvidence evidence, String targetClass, String member) {
        Resolution resolution = ViewTargetRegistry.over(view, evidence).resolve(targetClass, member);
        return ((Resolution.Unresolved) resolution).refusal();
    }

    /** 视野完整＋并进了库 jar：这是「目标真的不存在」能出口的最低条件。 */
    private static ViewEvidence completeView() {
        return new ViewEvidence(ViewEvidence.Completeness.COMPLETE, 3, "client-jar+libraries");
    }

    /** 同一份索引、只是没表态完整：唯一变量。 */
    private static ViewEvidence incompleteView() {
        return new ViewEvidence(ViewEvidence.Completeness.INCOMPLETE, 3, "client-jar+libraries");
    }

    /** 三个命名空间都没有这个类：视图给出的正面否定。 */
    private static HostClassView viewWithoutTheClass() {
        return new HostClassView() {
            @Override
            public Set<String> internalNames() {
                return Set.of("net/minecraft/class_310");
            }

            @Override
            public byte[] bytesOf(String internalName) {
                return null;
            }

            @Override
            public Lookup resolve(String anyName) {
                return new Lookup.Absent(anyName);
            }

            @Override
            public MemberLookup resolveMember(String owner, String name, String descriptor) {
                return new MemberLookup.Uncovered(owner, name, descriptor, "这条用例不查成员");
            }
        };
    }

    /** 类在、成员不在：成员级的正面否定。 */
    private static HostClassView viewWithoutTheMember() {
        return new HostClassView() {
            @Override
            public Set<String> internalNames() {
                return Set.of("net/minecraft/class_310");
            }

            @Override
            public byte[] bytesOf(String internalName) {
                return null;
            }

            @Override
            public Lookup resolve(String anyName) {
                return new Lookup.Hit("net/minecraft/class_310", "intermediary");
            }

            @Override
            public MemberLookup resolveMember(String owner, String name, String descriptor) {
                return new MemberLookup.MemberAbsent(owner, name, descriptor, Set.of());
            }
        };
    }

    /** 我们答不了：索引没覆盖到这个命名空间。 */
    private static HostClassView uncoveredView() {
        return new HostClassView() {
            @Override
            public Set<String> internalNames() {
                return Set.of();
            }

            @Override
            public byte[] bytesOf(String internalName) {
                return null;
            }

            @Override
            public Lookup resolve(String anyName) {
                return new Lookup.Uncovered(anyName, "本次索引一个类都没有（provenance=absent）");
            }

            @Override
            public MemberLookup resolveMember(String owner, String name, String descriptor) {
                return new MemberLookup.Uncovered(owner, name, descriptor, "这条用例不查成员");
            }
        };
    }
}
