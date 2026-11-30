package dev.unimute.preflight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.Attribution;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.IrFixtures;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 预检的可判定规则：required=true 的目标缺失按模组缺陷拒绝；required=false 的目标缺失放行并记入静态计划；
 * 冲突必须有可重算的见证（CLS-001）。
 */
class MixinPreflightTest {

    /** 契约登记表把 CLS-005 挂在这个名字上；行为已按 B2 分流为 required=true → MOD_DEFECT。 */
    @Test
    void missingInjectionTargetRefusesLoadAsLoaderDefect() {
        UmIr.Mod mod = IrFixtures.mod("examplemod", List.of(IrFixtures.overwriteTick()));

        MixinPreflight.Result result = new MixinPreflight().check(List.of(mod), IrFixtures.registryContaining(Set.of()));

        MixinPreflight.Result.Refused refused = assertInstanceOf(MixinPreflight.Result.Refused.class, result);
        assertEquals(1, refused.refusals().size());
        LoadRefusal refusal = refused.refusals().get(0);
        // a03c90423 之后：注册表里没有投影表、目标是官方名，这一档记「名字没投过去」（我方债），
        // 不是「模组声明的目标落空」（模组缺陷）——旧断言写的是后者，比代码旧。
        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind(), "名字没投过去是我们的事");
        assertEquals("MIXIN_TARGET_NAME_NOT_PROJECTED", refusal.code());
        assertEquals("examplemod", refusal.subject(), "subject 保持为 mod id");
        assertEquals("CLS-005", refusal.clause());
        assertTrue(refusal.detail().contains("net.minecraft.client.MinecraftClient#tick()V"));
        assertTrue(refusal.detail().contains("class#member"), "detail 保留目标声明的 path");
        assertTrue(refusal.detail().contains("策略 OVERWRITE"), "detail 保留目标声明的策略");
        assertTrue(refusal.detail().contains("MIXIN_TARGET_MEMBER_UNRESOLVED"), "detail 保留注册表给出的具体解析码");
        assertInstanceOf(Attribution.SingleModArtifact.class, refusal.attribution());
    }

    @Test
    void optionalMixinsMissingTargetPassAndAreRecordedInThePlan() {
        UmIr.Mod mod = IrFixtures.mod(
                "examplemod",
                List.of(IrFixtures.overwriteTick(),
                        IrFixtures.target("net.minecraft.entity.LivingEntity", "jump()V", UmIr.InjectionStrategy.INJECT)),
                false);

        MixinPreflight.Result result = new MixinPreflight().check(List.of(mod), IrFixtures.registryContaining(Set.of()));

        MixinPreflight.Result.Accepted accepted = assertInstanceOf(MixinPreflight.Result.Accepted.class, result);
        assertEquals(2, accepted.plan().skipped(), "required=false 的两个缺失目标都被跳过");
        assertEquals(2, accepted.plan().optionalInapplicable().size());
        assertEquals(
                "net.minecraft.entity.LivingEntity#jump()V",
                accepted.plan().optionalInapplicable().get(1).target());
        assertEquals("examplemod", accepted.plan().optionalInapplicable().get(0).declaredBy());
        assertTrue(accepted.plan().bySlot().isEmpty(), "被跳过的目标不得进入插槽计划");
    }

    @Test
    void eachModAlonePassesButTogetherConflict() {
        List<UmIr.Mod> both = IrFixtures.twoConflictingMods();
        InjectionTargetRegistry registry =
                IrFixtures.registryContaining(IrFixtures.slot(IrFixtures.MINECRAFT, IrFixtures.TICK));

        for (UmIr.Mod mod : both) {
            MixinPreflight.Result alone = new MixinPreflight().check(List.of(mod), registry);
            assertInstanceOf(MixinPreflight.Result.Accepted.class, alone, "单独存在时 " + mod.mod().id() + " 必须通过");
        }

        MixinPreflight.Result together = new MixinPreflight().check(both, registry);

        MixinPreflight.Result.Refused refused = assertInstanceOf(MixinPreflight.Result.Refused.class, together);
        LoadRefusal refusal = refused.refusals().get(0);
        assertEquals(FailureKind.MOD_CONFLICT, refusal.kind());
        Attribution.ConflictWitness witness = assertInstanceOf(Attribution.ConflictWitness.class, refusal.attribution());
        assertEquals(List.of("modalpha", "modbeta"), witness.minimalConflictSet());
        assertTrue(witness.singletonVerdicts().values().stream().allMatch(Boolean::booleanValue));
    }

    @Test
    void nonExclusiveStrategiesDoNotConflict() {
        List<UmIr.Mod> both = List.of(
                IrFixtures.mod("modalpha", List.of(
                        IrFixtures.target(IrFixtures.MINECRAFT, IrFixtures.TICK, UmIr.InjectionStrategy.INJECT))),
                IrFixtures.mod("modbeta", List.of(
                        IrFixtures.target(IrFixtures.MINECRAFT, IrFixtures.TICK, UmIr.InjectionStrategy.INJECT))));
        InjectionTargetRegistry registry =
                IrFixtures.registryContaining(IrFixtures.slot(IrFixtures.MINECRAFT, IrFixtures.TICK));

        MixinPreflight.Result result = new MixinPreflight().check(both, registry);

        assertInstanceOf(MixinPreflight.Result.Accepted.class, result, "非排他策略可以共存，不得误判为冲突");
    }

    @Test
    void acceptedPlanIsDeterministicAndComplete() {
        UmIr.Mod mod = IrFixtures.mod("examplemod", List.of(IrFixtures.overwriteTick()));
        InjectionTargetRegistry registry =
                IrFixtures.registryContaining(IrFixtures.slot(IrFixtures.MINECRAFT, IrFixtures.TICK));

        MixinPreflight.Result.Accepted first =
                assertInstanceOf(MixinPreflight.Result.Accepted.class, new MixinPreflight().check(List.of(mod), registry));
        MixinPreflight.Result.Accepted second =
                assertInstanceOf(MixinPreflight.Result.Accepted.class, new MixinPreflight().check(List.of(mod), registry));

        String key = IrFixtures.MINECRAFT + "#" + IrFixtures.TICK;
        assertEquals(Set.of(key), first.plan().bySlot().keySet());
        assertEquals(1, first.plan().bySlot().get(key).size());
        assertEquals("examplemod", first.plan().bySlot().get(key).get(0).modId());
        assertEquals(first.plan().bySlot(), second.plan().bySlot(), "同一输入必须产出同一静态计划");
        assertFalse(first.plan().bySlot().get(key).get(0).origin().pointer().isBlank());
    }

    @Test
    void oneModOverwritingAndInjectingTheSameTargetIsNotAConflict() {
        UmIr.Mod overwriting = IrFixtures.mod(
                "modalpha",
                List.of(IrFixtures.target(
                        IrFixtures.MINECRAFT, IrFixtures.TICK, UmIr.InjectionStrategy.OVERWRITE)));
        UmIr.Mod injecting = IrFixtures.mod(
                "modalpha",
                List.of(IrFixtures.target(IrFixtures.MINECRAFT, IrFixtures.TICK, UmIr.InjectionStrategy.INJECT)));
        InjectionTargetRegistry registry =
                IrFixtures.registryContaining(IrFixtures.slot(IrFixtures.MINECRAFT, IrFixtures.TICK));

        MixinPreflight.Result result = new MixinPreflight().check(List.of(overwriting, injecting), registry);

        assertInstanceOf(
                MixinPreflight.Result.Accepted.class, result, "同一模组的 OVERWRITE + INJECT 不构成跨模组冲突");
    }

    @Test
    void allRefusalsAreReportedNotJustTheFirst() {
        UmIr.Mod mod = IrFixtures.mod(
                "examplemod",
                List.of(
                        IrFixtures.target("net.minecraft.client.MinecraftClient", "tick()V", UmIr.InjectionStrategy.OVERWRITE),
                        IrFixtures.target("net.minecraft.entity.LivingEntity", "jump()V", UmIr.InjectionStrategy.INJECT)));

        MixinPreflight.Result.Refused refused = assertInstanceOf(
                MixinPreflight.Result.Refused.class,
                new MixinPreflight().check(List.of(mod), IrFixtures.registryContaining(Set.of())));

        assertEquals(2, refused.refusals().size(), "两个未解析目标必须都出现在拒绝记录里，便于一次修完");
    }
}
