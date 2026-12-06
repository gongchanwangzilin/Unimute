package dev.unimute.preflight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.Attribution;
import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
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

    /**
     * 目标类查不到时，归因由**索引完整度**决定：完整才归模组，不完整就是我们没看清。
     *
     * <p>两条用例的唯一变量是 {@code classCoverage}——只做一条，那条判据等于常量：
     * 要么永远把责任推给模组（漏掉「我们的索引没覆盖」这一大片），要么永远归我方（正常模组被记成我们的债，
     * 玩家去找模组作者，作者说不是他的问题，两边都输）。
     */
    @Test
    void missingTargetClassWithIncompleteIndexIsOurDebt() {
        MixinPreflight.Result result = new MixinPreflight()
                .check(List.of(requiredMod()), registryResolvingToClassAbsent(InjectionTargetRegistry.ClassCoverage.INCOMPLETE));

        LoadRefusal refusal = assertInstanceOf(MixinPreflight.Result.Refused.class, result).refusals().get(0);
        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind(),
                "索引没覆盖到那个命名空间，判不了「本版本没有这个类」，举证责任在我们这边");
        assertEquals("MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT", refusal.code());
        assertTrue(refusal.detail().contains("MIXIN_TARGET_CLASS_UNRESOLVED"), refusal.detail());
        assertTrue(refusal.detail().contains("coverage=INCOMPLETE"), "理由要带覆盖度证据：" + refusal.detail());
        assertInstanceOf(Attribution.LoaderInternal.class, refusal.attribution());
    }

    @Test
    void missingTargetClassWithCompleteIndexIsTheModsDeclarationsFault() {
        MixinPreflight.Result result = new MixinPreflight()
                .check(List.of(requiredMod()), registryResolvingToClassAbsent(InjectionTargetRegistry.ClassCoverage.COMPLETE));

        LoadRefusal refusal = assertInstanceOf(MixinPreflight.Result.Refused.class, result).refusals().get(0);
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind(),
                "索引在该命名空间上完整，类不在这里就是本版本没有——模组声明落空");
        assertEquals("MIXIN_REQUIRED_TARGET_UNRESOLVED", refusal.code());
        assertEquals("examplemod", refusal.subject(), "subject 保持为 mod id");
        assertEquals("CLS-005", refusal.clause());
        assertTrue(refusal.detail().contains("net.minecraft.client.MinecraftClient#tick()V"), refusal.detail());
        assertTrue(refusal.detail().contains("策略 OVERWRITE"), "detail 保留目标声明的策略：" + refusal.detail());
        assertTrue(refusal.detail().contains("coverage=COMPLETE"), "理由要带覆盖度证据：" + refusal.detail());
        assertInstanceOf(Attribution.SingleModArtifact.class, refusal.attribution());
    }

    private static UmIr.Mod requiredMod() {
        return IrFixtures.mod("examplemod", List.of(IrFixtures.overwriteTick()));
    }

    /** 解析一律以「目标类不存在」拒绝的注册表，覆盖度由调用方规定：只改这一个变量。 */
    private static InjectionTargetRegistry registryResolvingToClassAbsent(
            InjectionTargetRegistry.ClassCoverage coverage) {
        return new InjectionTargetRegistry() {
            @Override
            public InjectionTargetRegistry.Resolution resolve(String targetClass, String member) {
                String slot = targetClass + "#" + member;
                return new InjectionTargetRegistry.Resolution.Unresolved(Refusals.capabilityGap(
                        "mixin-preflight",
                        "夹具注册表：按调用方指定的覆盖度判「类是否存在」",
                        "CLS-005",
                        CapabilityGapCodes.Code.MIXIN_TARGET_CLASS_UNRESOLVED.code(),
                        slot,
                        "夹具注册表把 " + slot + " 判成目标类不在宿主"));
            }

            @Override
            public ClassCoverage classCoverage(String targetClass) {
                return coverage;
            }
        };
    }

    @Test
    void optionalMixinsMissingTargetPassAndAreRecordedInThePlan() {
        UmIr.Mod mod = IrFixtures.mod(
                "examplemod",
                List.of(IrFixtures.target("net.minecraft.entity.Animal", "tick()V", UmIr.InjectionStrategy.INJECT),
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
