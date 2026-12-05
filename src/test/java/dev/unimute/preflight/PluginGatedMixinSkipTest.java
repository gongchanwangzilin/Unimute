package dev.unimute.preflight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.Refusals;
import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.IrFixtures;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 带 {@code plugin} 的配置是**条件适用**，不是无条件必需：目标类缺席时上游跳过这条 mixin，不报错。
 *
 * <p>真实形态：modernfix 的 32 个 mixin、oculus 的 45 个 mixin 全挂在带 {@code plugin} 的配置里，
 * 目标是 sodium / cofh / kubejs 这些可选兼容模组的类。我们照旧按「必需目标」判，于是这些正常制品整件被拒
 * （`MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT`）——那不是我们的债，也不是模组的错，是我们把上游的宽容
 * 读成了严格。
 *
 * <p>两个方向各一条，缺一条这条判据就是单向的：
 *
 * <ul>
 *   <li>条件适用的 mixin + 目标类缺席 ⇒ **跳过并留痕**，制品不被拒；</li>
 *   <li>没有那条标记 + 目标类缺席 ⇒ **照样拒**（证明没有把严格面一起放宽）；</li>
 *   <li>条件适用的 mixin + 目标类在、成员不在 ⇒ **照样拒**（那不是「不适用」，是「适用但落不了地」）。</li>
 * </ul>
 */
class PluginGatedMixinSkipTest {

    private static final String CONFIG = "examplemod.mixins.json";
    private static final String MIXIN_CLASS = "com.example.mixin.ExampleMixin";
    private static final String MIXIN_ENTRY = "com/example/mixin/ExampleMixin.class";
    private static final String TARGET_CLASS = "me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer";
    private static final String TARGET_MEMBER = "render()V";

    @Test
    void aConditionallyApplicableMixinWithAnAbsentClassIsSkippedAndCounted() {
        MixinPreflight.Result result =
                new MixinPreflight().check(List.of(mod(true, true)), absentClassRegistry());

        MixinPreflight.Result.Accepted accepted =
                assertInstanceOf(MixinPreflight.Result.Accepted.class, result, "目标类缺席但这条 mixin 是条件适用的，不许判整件制品");
        assertEquals(1, accepted.plan().conditionalSkipped(), "跳过必须可数：0 会让「判据没生效」看起来像「本来就没有」");

        MixinPreflight.OptionalMixinInapplicable skipped = accepted.plan().optionalInapplicable().get(0);
        String reason = skipped.reason();
        assertTrue(reason.contains(MixinPreflight.Plan.CONDITIONAL_SKIP_MARKER), "理由要写出这一档的来源: " + reason);
        assertTrue(reason.contains(CONFIG), "理由要点名配置，读台账的人才知道是哪份配置被跳过: " + reason);
        assertTrue(reason.contains(TARGET_CLASS), "理由要点名目标类: " + reason);
        assertTrue(
                reason.contains(CapabilityGapCodes.Code.MIXIN_TARGET_CLASS_UNRESOLVED.code()),
                "理由要带注册表给出的具体解析码: " + reason);

        String line = accepted.plan().conditionalSkipLine();
        assertTrue(line.startsWith("mixin.skipped.plugin=1"), "摘要行要能数出来: " + line);
        assertTrue(line.contains(MIXIN_CLASS), "摘要行要点名是哪个 mixin: " + line);
    }

    @Test
    void aMixinWithoutTheConditionalFlagIsStillRefused() {
        MixinPreflight.Result result =
                new MixinPreflight().check(List.of(mod(true, false)), absentClassRegistry());

        MixinPreflight.Result.Refused refused = assertInstanceOf(
                MixinPreflight.Result.Refused.class, result, "没有条件适用标记的目标缺席仍然要拒——不许借这一档把严格面一起放宽");
        assertEquals(
                CapabilityGapCodes.Code.MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT.code(),
                refused.refusals().get(0).code(),
                "严格面没被放宽：同一个缺席类，少了条件适用标记就该按原码拒");
    }

    @Test
    void aConditionallyApplicableMixinWhoseMemberIsMissingIsStillRefused() {
        MixinPreflight.Result result =
                new MixinPreflight().check(List.of(mod(true, true)), missingMemberRegistry());

        assertInstanceOf(
                MixinPreflight.Result.Refused.class,
                result,
                "类在、成员不在不是「不适用」而是「适用但落不了地」：跳过它等于静默删掉玩家的功能");
    }

    @Test
    void anEmptyRunExplainsWhyTheCountIsZero() {
        MixinPreflight.Plan plan = new MixinPreflight.Plan(
                java.util.Map.<String, List<MixinPreflight.SlotClaim>>of());

        String line = plan.conditionalSkipLine();
        assertTrue(line.startsWith("mixin.skipped.plugin=0"), "没有跳过时也要给这一行: " + line);
        assertTrue(line.contains("reason="), "N=0 必须写清为什么是 0，否则与「判据没生效」分不开: " + line);
    }

    /** @param conditional 是否把 mixin 标成条件适用（{@code @Pseudo} / 带 {@code plugin} 的配置共用一个 IR 槽） */
    private static UmIr.Mod mod(boolean configRequired, boolean conditional) {
        UmIr.MixinClass mixin = new UmIr.MixinClass(
                MIXIN_CLASS,
                MIXIN_ENTRY,
                List.of(IrFixtures.target(TARGET_CLASS, TARGET_MEMBER, UmIr.InjectionStrategy.INJECT)),
                new UmIr.Origin("FABRIC", CONFIG, "/mixins/0"));
        if (conditional) {
            mixin = mixin.asOptional();
        }
        UmIr.MixinConfig config = new UmIr.MixinConfig(
                CONFIG,
                CONFIG,
                "com.example.mixin",
                configRequired,
                List.of(),
                List.of(mixin),
                new UmIr.Origin("FABRIC", CONFIG, "/mixins/0"));
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                new UmIr.Artifact("examplemod.jar", "0".repeat(64), 128L),
                new UmIr.Identity("examplemod", "1.0.0", null),
                List.of(),
                List.of(config),
                List.of(),
                List.of());
    }

    /** 目标类整体不在索引里的注册表：类级缺席，正是这一档要放行的形态。 */
    private static InjectionTargetRegistry absentClassRegistry() {
        return registryReturning(CapabilityGapCodes.Code.MIXIN_TARGET_CLASS_UNRESOLVED.code());
    }

    /** 类在、成员不在的注册表：这一档不许被跳过。 */
    private static InjectionTargetRegistry missingMemberRegistry() {
        return registryReturning(CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_UNRESOLVED.code());
    }

    private static InjectionTargetRegistry registryReturning(String code) {
        return new InjectionTargetRegistry() {
            @Override
            public UmIr.Side hostSide() {
                return UmIr.Side.BOTH;
            }

            @Override
            public Resolution resolve(String targetClass, String member) {
                return new Resolution.Unresolved(Refusals.capabilityGap(
                        "mixin-preflight",
                        "夹具注册表：按指定码回答目标不可解析",
                        "CLS-005",
                        code,
                        targetClass + "#" + member,
                        "夹具注册表按 " + code + " 回答 " + targetClass + "#" + member));
            }
        };
    }
}
