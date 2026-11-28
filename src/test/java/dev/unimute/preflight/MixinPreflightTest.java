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

/** 预检的两条可判定规则：目标缺失即加载器缺陷（CLS-005），冲突必须有可重算的见证（CLS-001）。 */
class MixinPreflightTest {

    @Test
    void missingInjectionTargetRefusesLoadAsLoaderDefect() {
        UmIr.Mod mod = IrFixtures.mod("examplemod", List.of(IrFixtures.overwriteTick()));

        MixinPreflight.Result result = new MixinPreflight().check(List.of(mod), IrFixtures.registryContaining(Set.of()));

        MixinPreflight.Result.Refused refused = assertInstanceOf(MixinPreflight.Result.Refused.class, result);
        assertEquals(1, refused.refusals().size());
        LoadRefusal refusal = refused.refusals().get(0);
        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind());
        assertEquals("MIXIN_TARGET_MEMBER_UNRESOLVED", refusal.code(), "拒绝记录必须携带注册表给出的具体码");
        assertEquals("examplemod", refusal.subject(), "subject 保持为 mod id");
        assertEquals("CLS-005", refusal.clause());
        assertTrue(refusal.detail().contains("net.minecraft.client.MinecraftClient#tick()V"));
        assertTrue(refusal.detail().contains("class#member"), "detail 保留目标声明的 path");
        assertTrue(refusal.detail().contains("策略 OVERWRITE"), "detail 保留目标声明的策略");
        Attribution.LoaderInternal evidence = assertInstanceOf(Attribution.LoaderInternal.class, refusal.attribution());
        assertTrue(evidence.reproducibleWithoutAnyMod(), "插槽解析失败与模组语义无关，必须可脱离模组复现");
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
