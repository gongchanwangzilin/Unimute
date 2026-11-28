package dev.unimute.preflight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.IrFixtures;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 侧别判定：预检只按「模组声明的侧别与宿主侧别是否兼容」来判，不按类名或别的证据猜。
 *
 * <p>三条钉子：
 *
 * <ol>
 *   <li>兼容的模组必须完整加载——客户端模组在整合宿主（缺省 BOTH）上不得因为声明而失活；</li>
 *   <li>不兼容的模组不进静态计划，并逐条留下 {@link MixinPreflight.Plan#sideInapplicable()} 解释为什么，
 *       且<b>先于</b>目标解析：客户端注入目标在纯服务端宿主上本来就解析不到，不能因此判成加载器缺陷；</li>
 *   <li>不兼容的占用不参与冲突判定——它不会生效，所以不可能与别人抢插槽。</li>
 * </ol>
 */
class SideCompatibilityTest {

    private static final String SLOT = IrFixtures.MINECRAFT + "#" + IrFixtures.TICK;

    private final MixinPreflight preflight = new MixinPreflight();

    @Test
    void clientModLoadsOnTheIntegratedHostAndKeepsItsSideInThePlan() {
        UmIr.Mod mod = IrFixtures.mod(
                "sodium", List.of(IrFixtures.overwriteTick()), true, UmIr.Side.CLIENT);

        MixinPreflight.Result.Accepted accepted = assertInstanceOf(
                MixinPreflight.Result.Accepted.class,
                preflight.check(List.of(mod), IrFixtures.registryContaining(Set.of(SLOT))),
                "整合宿主两侧都在，客户端模组必须可加载");

        MixinPreflight.SlotClaim claim = accepted.plan().bySlot().get(SLOT).get(0);
        assertEquals(UmIr.Side.CLIENT, claim.side(), "计划里必须留下声明侧别，审计时才能分辨生效缘由");
        assertEquals(0, accepted.plan().sideSkipped());
    }

    @Test
    void serverOnlyModIsSkippedWithEvidenceInsteadOfRefusedOnAClientOnlyHost() {
        UmIr.Mod mod = IrFixtures.mod(
                "servermod", List.of(IrFixtures.overwriteTick()), true, UmIr.Side.SERVER);

        MixinPreflight.Result.Accepted accepted = assertInstanceOf(
                MixinPreflight.Result.Accepted.class,
                preflight.check(
                        List.of(mod),
                        IrFixtures.registryContaining(Set.of(), UmIr.Side.CLIENT)),
                "侧别不兼容是“不该生效”，不是“制品有问题”，更不是加载器缺陷");

        assertTrue(accepted.plan().bySlot().isEmpty(), "不兼容的注入不得进入静态计划");
        MixinPreflight.SideInapplicable skipped =
                accepted.plan().sideInapplicable().get(0);
        assertEquals("servermod", skipped.modId());
        assertEquals(SLOT, skipped.target());
        assertEquals(UmIr.Side.SERVER, skipped.modSide());
        assertEquals(UmIr.Side.CLIENT, skipped.hostSide());
        assertEquals(1, accepted.plan().sideSkipped());
        assertEquals(0, accepted.plan().skipped(), "侧别跳过与 required=false 跳过是两回事，不得混计");
    }

    @Test
    void sideIncompatibleClaimsAreSkippedBeforeTargetResolution() {
        UmIr.Mod clientMod = IrFixtures.mod(
                "iris", List.of(IrFixtures.overwriteTick()), true, UmIr.Side.CLIENT);
        UmIr.Mod serverMod = IrFixtures.mod(
                "servermod", List.of(IrFixtures.overwriteTick()), true, UmIr.Side.SERVER);

        MixinPreflight.Result result = preflight.check(
                List.of(clientMod, serverMod),
                IrFixtures.registryContaining(Set.of(SLOT), UmIr.Side.SERVER));

        MixinPreflight.Result.Accepted accepted = assertInstanceOf(
                MixinPreflight.Result.Accepted.class,
                result,
                "客户端注入目标在服务端宿主上解析不到，但那条注入本来就不生效，不得判成 MIXIN_REQUIRED_TARGET_UNRESOLVED");
        assertEquals(
                List.of("servermod"),
                accepted.plan().bySlot().get(SLOT).stream().map(MixinPreflight.SlotClaim::modId).toList(),
                "只有服务端模组的占用进入计划");
        assertEquals(
                List.of("iris"), accepted.plan().sideInapplicable().stream()
                        .map(MixinPreflight.SideInapplicable::modId)
                        .toList(),
                "客户端模组的注入逐条记为因侧别不生效，而不是被悄悄丢掉");
    }

    @Test
    void sideIncompatibleClaimsCannotCauseAConflict() {
        UmIr.Mod clientMod = IrFixtures.mod(
                "sodium", List.of(IrFixtures.overwriteTick()), true, UmIr.Side.CLIENT);
        UmIr.Mod bothSides = IrFixtures.mod(
                "libmod", List.of(IrFixtures.overwriteTick()), true, UmIr.Side.BOTH);

        MixinPreflight.Result result = preflight.check(
                List.of(clientMod, bothSides), IrFixtures.registryContaining(Set.of(SLOT), UmIr.Side.SERVER));

        MixinPreflight.Result.Accepted accepted = assertInstanceOf(
                MixinPreflight.Result.Accepted.class,
                result,
                "客户端模组的 OVERWRITE 在服务端宿主上不生效，不得与双侧模组判成排他冲突");
        assertEquals(
                List.of("libmod"),
                accepted.plan().bySlot().get(SLOT).stream().map(MixinPreflight.SlotClaim::modId).toList());
    }

    @Test
    void compatibilityOnlyCaresAboutTheDeclaredSidesNotAboutWhichClassesExist() {
        UmIr.Mod clientMod = IrFixtures.mod(
                "sodium", List.of(IrFixtures.overwriteTick()), true, UmIr.Side.CLIENT);

        MixinPreflight.Result.Accepted onClient = assertInstanceOf(
                MixinPreflight.Result.Accepted.class,
                preflight.check(List.of(clientMod), IrFixtures.registryContaining(Set.of(SLOT), UmIr.Side.CLIENT)));
        MixinPreflight.Result.Accepted onServerMod = assertInstanceOf(
                MixinPreflight.Result.Accepted.class,
                preflight.check(List.of(clientMod), IrFixtures.registryContaining(Set.of(SLOT), UmIr.Side.SERVER)));

        assertEquals(1, onClient.plan().bySlot().size(), "客户端宿主上客户端模组生效");
        assertEquals(0, onServerMod.plan().bySlot().size(), "服务端宿主上同一个模组源不生效");
    }
}
