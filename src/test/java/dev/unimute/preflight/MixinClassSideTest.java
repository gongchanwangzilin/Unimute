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
 * 类级侧别：模组本身在宿主上兼容，也不等于它每一份注入都生效。Mixin 配置里 {@code client} / {@code server}
 * 清单带来的单侧可见性（{@link UmIr.MixinClass#side()}）必须逐类裁剪，否则服务端宿主会应用客户端 mixin。
 *
 * <p>三条钉子：单侧类不进计划但逐条留证；裁剪先于目标解析（客户端目标在服务端宿主上本来就解析不到，
 * 不能因此判成加载器缺陷）；两侧声明的类不受影响。
 */
class MixinClassSideTest {

    private static final String SLOT = IrFixtures.MINECRAFT + "#" + IrFixtures.TICK;

    private final MixinPreflight preflight = new MixinPreflight();

    @Test
    void clientOnlyClassIsSkippedOnAServerHostBeforeTargetResolution() {
        UmIr.Mod mod = modWithClasses(UmIr.Side.BOTH, mixinClass("ClientMixin", UmIr.Side.CLIENT));

        MixinPreflight.Result.Accepted accepted = assertInstanceOf(
                MixinPreflight.Result.Accepted.class,
                preflight.check(
                        List.of(mod),
                        IrFixtures.registryContaining(Set.of(), UmIr.Side.SERVER)),
                "客户端 mixin 的目标在服务端宿主上解析不到，但那条注入本来就不生效，不得判成加载器缺陷");

        assertTrue(accepted.plan().bySlot().isEmpty(), "客户端 mixin 不得进入服务端宿主的静态计划");
        MixinPreflight.SideInapplicable skipped =
                accepted.plan().sideInapplicable().get(0);
        assertEquals("examplemod", skipped.modId());
        assertEquals(SLOT, skipped.target());
        assertEquals(UmIr.Side.CLIENT, skipped.modSide(), "留证必须点名被裁剪的类级侧别");
        assertEquals(UmIr.Side.SERVER, skipped.hostSide());
        assertEquals(1, accepted.plan().sideSkipped());
        assertEquals(0, accepted.plan().skipped(), "类级裁剪与 required=false 跳过是两回事，不得混计");
    }

    @Test
    void serverOnlyClassIsSkippedOnAClientHost() {
        UmIr.Mod mod = modWithClasses(UmIr.Side.BOTH, mixinClass("ServerMixin", UmIr.Side.SERVER));

        MixinPreflight.Result.Accepted accepted = assertInstanceOf(
                MixinPreflight.Result.Accepted.class,
                preflight.check(
                        List.of(mod),
                        IrFixtures.registryContaining(Set.of(SLOT), UmIr.Side.CLIENT)));

        assertTrue(accepted.plan().bySlot().isEmpty());
        assertEquals(UmIr.Side.SERVER, accepted.plan().sideInapplicable().get(0).modSide());
    }

    @Test
    void bothSidedClassesStayOnBothHosts() {
        UmIr.Mod mod = modWithClasses(UmIr.Side.BOTH, mixinClass("CommonMixin", UmIr.Side.BOTH));

        for (UmIr.Side host : List.of(UmIr.Side.CLIENT, UmIr.Side.SERVER)) {
            MixinPreflight.Result.Accepted accepted = assertInstanceOf(
                    MixinPreflight.Result.Accepted.class,
                    preflight.check(List.of(mod), IrFixtures.registryContaining(Set.of(SLOT), host)));

            assertEquals(1, accepted.plan().bySlot().get(SLOT).size(), host + " 宿主上双侧类必须生效");
            assertEquals(0, accepted.plan().sideSkipped());
        }
    }

    @Test
    void onlyTheInapplicableClassIsSkippedWhenAConfigMixesSides() {
        UmIr.Mod mod = modWithClasses(
                UmIr.Side.BOTH,
                mixinClass("ClientMixin", UmIr.Side.CLIENT, IrFixtures.MINECRAFT, "render()V"),
                mixinClass("CommonMixin", UmIr.Side.BOTH, IrFixtures.MINECRAFT, IrFixtures.TICK));

        MixinPreflight.Result.Accepted accepted = assertInstanceOf(
                MixinPreflight.Result.Accepted.class,
                preflight.check(
                        List.of(mod),
                        IrFixtures.registryContaining(
                                Set.of(SLOT, IrFixtures.MINECRAFT + "#render()V"), UmIr.Side.SERVER)));

        assertEquals(1, accepted.plan().bySlot().get(SLOT).size(), "同一配置里两侧的类仍然生效");
        assertEquals(
                List.of(IrFixtures.MINECRAFT + "#render()V"),
                accepted.plan().sideInapplicable().stream()
                        .map(MixinPreflight.SideInapplicable::target)
                        .toList(),
                "被裁剪的必须正好是客户端清单里的那条注入");
    }

    @Test
    void clientOnlyClassCannotCauseAnExclusiveConflictOnAServerHost() {
        UmIr.Mod clientMixin = modWithClasses(
                "sodium", UmIr.Side.BOTH, mixinClass("ClientMixin", UmIr.Side.CLIENT));
        UmIr.Mod bothSides = modWithClasses("libmod", UmIr.Side.BOTH, mixinClass("CommonMixin", UmIr.Side.BOTH));

        MixinPreflight.Result.Accepted accepted = assertInstanceOf(
                MixinPreflight.Result.Accepted.class,
                preflight.check(
                        List.of(clientMixin, bothSides),
                        IrFixtures.registryContaining(Set.of(SLOT), UmIr.Side.SERVER)),
                "客户端 mixin 在服务端宿主上不生效，不得与双侧模组判成排他冲突");

        assertEquals(
                List.of("libmod"),
                accepted.plan().bySlot().get(SLOT).stream().map(MixinPreflight.SlotClaim::modId).toList());
    }

    // ------------------------------------------------------------ 样本构造

    private static UmIr.MixinClass mixinClass(String simpleName, UmIr.Side side) {
        return mixinClass(simpleName, side, IrFixtures.MINECRAFT, IrFixtures.TICK);
    }

    private static UmIr.MixinClass mixinClass(
            String simpleName, UmIr.Side side, String targetClass, String member) {
        return new UmIr.MixinClass(
                "com.example.mixin." + simpleName,
                "com/example/mixin/" + simpleName + ".class",
                side,
                List.of(IrFixtures.target(targetClass, member, UmIr.InjectionStrategy.OVERWRITE)),
                new UmIr.Origin("FABRIC", "examplemod.mixins.json", "/mixins/0"));
    }

    private static UmIr.Mod modWithClasses(UmIr.Side modSide, UmIr.MixinClass... classes) {
        return modWithClasses("examplemod", modSide, classes);
    }

    private static UmIr.Mod modWithClasses(String modId, UmIr.Side modSide, UmIr.MixinClass... classes) {
        UmIr.Origin origin = new UmIr.Origin("FABRIC", modId + ".mixins.json", "/mixins/0");
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                modSide,
                new UmIr.Artifact(modId + ".jar", "0".repeat(64), 128L),
                new UmIr.Identity(modId, "1.0.0", null),
                List.of(),
                List.of(new UmIr.MixinConfig(
                        modId + ".mixins.json",
                        modId + ".mixins.json",
                        "com.example.mixin",
                        true,
                        List.of(),
                        List.of(classes),
                        origin)),
                List.of(),
                List.of());
    }
}
