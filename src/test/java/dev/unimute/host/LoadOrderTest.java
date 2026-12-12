package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.depend.DependencyGraph;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 五档装载顺序：每一档的落位、判不出时的退档留痕、同输入同顺序、以及「依赖结论只吃 {@link DependencyGraph}」。
 *
 * <p>为什么每条都要正反两面：只验「该放行的放行了」的判据通常是从没触发过的那个方向——第 1 档尤其如此，
 * 它的假阴性（一个用事件改机制的模组被判成普通档）本来就是设计的一部分，能被看见的唯一方式就是
 * 「判不出时必须留一行」，所以那一行也有用例。
 *
 * <p>主用例走 {@link LoaderPipeline#ordered(List, DependencyGraph.Verdict, LoadOrder.Evidence)}：
 * 排序的唯一入口在生产路径上，测试不许自造一条平行入口去自证。
 */
class LoadOrderTest {

    private static final UmIr.Origin ORIGIN = new UmIr.Origin("FABRIC", "fabric.mod.json", "/depends/lib");

    @Test
    void fiveTiersLandInTheirDeclaredOrder() {
        UmIr.Mod mechanism = modWithMixin("mechanism", "net.minecraft.world.level.Level");
        UmIr.Mod library = mod("library");
        UmIr.Mod plain = mod("plain");
        UmIr.Mod addon = mod("addon", required("library"));
        UmIr.Mod other = modWithMixin("other", "com.example.plain.PlainMixinTarget");
        List<UmIr.Mod> mods = List.of(mechanism, library, plain, addon, other);

        LoadOrder.Plan plan = LoaderPipeline.ordered(mods, DependencyGraph.evaluate(mods), evidence(
                Map.of(
                        "net.minecraft.world.level.Level", LoadOrder.Owner.VANILLA,
                        "com.example.plain.PlainMixinTarget", LoadOrder.Owner.OTHER_MOD),
                Set.of(),
                Set.of()));

        assertEquals(List.of("mechanism", "library", "plain", "addon", "other"), ids(plan),
                "五档必须是 机制修改 → 依赖 → 普通 → 附属 → 改别的模组: " + plan.report());
        assertEquals(LoadOrder.Tier.MECHANISM_MODIFICATION, plan.tierOf("mechanism.jar"));
        assertEquals(LoadOrder.Tier.DEPENDENCY, plan.tierOf("library.jar"));
        assertEquals(LoadOrder.Tier.ORDINARY, plan.tierOf("plain.jar"));
        assertEquals(LoadOrder.Tier.ADDON, plan.tierOf("addon.jar"));
        assertEquals(LoadOrder.Tier.MODIFIES_OTHER_MOD, plan.tierOf("other.jar"));
        assertTrue(plan.notes().isEmpty(), "证据齐全时不该有例外行: " + plan.notes());
    }

    @Test
    void vanillaRegistryAndDataOverridesAlsoLandInTheFirstTier() {
        UmIr.Mod registers = mod("registers");
        UmIr.Mod datapack = mod("datapack");
        UmIr.Mod plain = mod("plain");
        List<UmIr.Mod> mods = List.of(registers, datapack, plain);

        LoadOrder.Plan plan = LoaderPipeline.ordered(mods, DependencyGraph.evaluate(mods),
                evidence(Map.of(), Set.of("registers.jar"), Set.of("datapack.jar")));

        assertEquals(LoadOrder.Tier.MECHANISM_MODIFICATION, plan.tierOf("registers.jar"),
                "注册进原版注册表是第 1 档的三条间接证据之一: " + plan.report());
        assertEquals(LoadOrder.Tier.MECHANISM_MODIFICATION, plan.tierOf("datapack.jar"),
                "带 data/minecraft/** 覆盖同样是第 1 档的证据: " + plan.report());
        assertEquals(LoadOrder.Tier.ORDINARY, plan.tierOf("plain.jar"));
    }

    @Test
    void undecidableEvidenceFallsBackToOrdinaryWithATrace() {
        // 目标类不属于任何已加载制品、原版索引又不在手上：三种解释（原版 / 别人的 / 已卸载）判不出来。
        UmIr.Mod ambiguous = modWithMixin("ambiguous", "com.example.unknown.Target");
        List<UmIr.Mod> mods = List.of(ambiguous);

        LoadOrder.Plan plan = LoaderPipeline.ordered(mods, DependencyGraph.evaluate(mods), evidence(
                Map.of(),
                Set.of(),
                Set.of(),
                LoadOrder.Signal.UNKNOWN,
                LoadOrder.Signal.UNKNOWN));

        assertEquals(LoadOrder.Tier.ORDINARY, plan.tierOf("ambiguous.jar"),
                "判不出档位时按普通档放行，不许猜成第 1 档也不许猜成第 5 档: " + plan.report());
        assertEquals(1, plan.notes().size(), "退档必须留一行，不是悄悄处理: " + plan.notes());
        assertTrue(plan.notes().get(0).contains("证据不足，按普通档"), "留痕要写人话原句: " + plan.notes());
        assertTrue(plan.notes().get(0).contains("ambiguous.jar"), "留痕要点名是哪件制品: " + plan.notes());
    }

    @Test
    void aModThatDoesBothTouchesVanillaAndAnotherModIsPlacedLast() {
        // 既打原版类、又打别人的类：排在原版档会抢到被它修改的那件制品前面，所以第 5 档优先。
        UmIr.Mod both = modWithMixins("both", "net.minecraft.world.level.Level", "com.example.plain.PlainMixinTarget");
        UmIr.Mod plain = mod("plain");
        List<UmIr.Mod> mods = List.of(both, plain);

        LoadOrder.Plan plan = LoaderPipeline.ordered(mods, DependencyGraph.evaluate(mods), evidence(
                Map.of(
                        "net.minecraft.world.level.Level", LoadOrder.Owner.VANILLA,
                        "com.example.plain.PlainMixinTarget", LoadOrder.Owner.OTHER_MOD),
                Set.of(),
                Set.of()));

        assertEquals(List.of("plain", "both"), ids(plan),
                "改别的模组的制品必须排在它改的那件之后: " + plan.report());
        assertEquals(LoadOrder.Tier.MODIFIES_OTHER_MOD, plan.tierOf("both.jar"));
    }

    @Test
    void sameInputGivesTheSameOrderTwiceAndIgnoresTheInputOrder() {
        List<UmIr.Mod> mods = List.of(
                mod("plain-b"),
                modWithMixin("mechanism", "net.minecraft.client.Minecraft"),
                mod("library"),
                mod("plain-a"),
                mod("addon", required("library")),
                modWithMixin("other", "com.example.plain.PlainMixinTarget"));
        LoadOrder.Evidence evidence = evidence(
                Map.of(
                        "net.minecraft.client.Minecraft", LoadOrder.Owner.VANILLA,
                        "com.example.plain.PlainMixinTarget", LoadOrder.Owner.OTHER_MOD),
                Set.of(),
                Set.of());
        DependencyGraph.Verdict verdict = DependencyGraph.evaluate(mods);

        List<String> once = ids(LoaderPipeline.ordered(mods, verdict, evidence));
        List<String> twice = ids(LoaderPipeline.ordered(mods, verdict, evidence));
        List<UmIr.Mod> reversed = new ArrayList<>(mods);
        java.util.Collections.reverse(reversed);
        List<String> fromReversedInput = ids(LoaderPipeline.ordered(reversed, verdict, evidence));

        assertEquals(once, twice, "同一输入两次必须给出同一顺序");
        assertEquals(once, fromReversedInput, "顺序只取决于内容，不取决于入参顺序: " + once);
        assertEquals(List.of("mechanism", "library", "plain-a", "plain-b", "addon", "other"), once,
                "同档内按制品文件名（字典序），这也是确定性的一部分: " + once);
    }

    @Test
    void dependencyCycleKeepsTheGraphRefusalAndTheOrderStillTerminates() {
        UmIr.Mod alpha = mod("alpha", required("beta"));
        UmIr.Mod beta = mod("beta", required("alpha"));
        List<UmIr.Mod> mods = List.of(alpha, beta);

        DependencyGraph.Verdict verdict = DependencyGraph.evaluate(mods);
        DependencyGraph.Verdict.Refused refused = assertInstanceOf(DependencyGraph.Verdict.Refused.class, verdict,
                "依赖环的拒绝路径必须还在，不能被排序改写: " + verdict);
        assertTrue(refused.refusals().stream()
                        .anyMatch(refusal -> DependencyGraph.CODE_DEPENDENCY_CYCLE.equals(refusal.code())),
                "环必须仍然由依赖校验以 DEPENDENCY_CYCLE 拒绝: " + refused.refusals());

        LoadOrder.Evidence evidence = evidence(Map.of(), Set.of(), Set.of());
        LoadOrder.Plan once = LoaderPipeline.ordered(mods, verdict, evidence);
        LoadOrder.Plan twice = LoaderPipeline.ordered(mods, verdict, evidence);

        assertEquals(ids(once), ids(twice), "成环时顺序也必须确定，不许每次不一样");
        assertEquals(2, once.mods().size(), "两件单元都在，排序不替依赖校验做判决");
        assertTrue(once.notes().stream().anyMatch(note -> note.contains("依赖环")),
                "成环要留一行，说明排序是怎么退的: " + once.notes());
    }

    @Test
    void tiersTwoAndFourComeOnlyFromTheGraphsRequiredEdges() {
        UmIr.Mod lib = mod("lib");
        UmIr.Mod depender = mod("depender", required("lib"));
        UmIr.Mod recommender = mod("recommender", new UmIr.Dependency(
                "lib", UmIr.DependencyKind.RECOMMENDS, ">=1.0.0", ORIGIN));
        List<UmIr.Mod> mods = List.of(lib, depender, recommender);

        LoadOrder.Plan plan = LoaderPipeline.ordered(mods, DependencyGraph.evaluate(mods),
                evidence(Map.of(), Set.of(), Set.of()));

        assertEquals(LoadOrder.Tier.DEPENDENCY, plan.tierOf("lib.jar"),
                "被必需依赖引用 = 第 2 档: " + plan.report());
        assertEquals(LoadOrder.Tier.ADDON, plan.tierOf("depender.jar"),
                "自己必需依赖别人 = 第 4 档: " + plan.report());
        assertEquals(LoadOrder.Tier.ORDINARY, plan.tierOf("recommender.jar"),
                "RECOMMENDS 不构成装载顺序约束，身体验成 2/4 档就是把元数据读成了依赖: " + plan.report());
        assertTrue(plan.mods().indexOf(lib) < plan.mods().indexOf(depender),
                "依赖必须排在依赖方之前: " + ids(plan));
    }

    @Test
    void aDuplicateModIdStopsTheSortInsteadOfPickingOneSilently() {
        List<UmIr.Mod> mods = List.of(mod("twice"), mod("twice"));
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> LoaderPipeline.ordered(mods, DependencyGraph.evaluate(List.of(mods.get(0))),
                        evidence(Map.of(), Set.of(), Set.of())));
        assertTrue(thrown.getMessage().contains("twice"), thrown.getMessage());
    }

    private static List<String> ids(LoadOrder.Plan plan) {
        return plan.mods().stream().map(mod -> mod.mod().id()).toList();
    }

    private static LoadOrder.Evidence evidence(
            Map<String, LoadOrder.Owner> owners, Set<String> registers, Set<String> vanillaData) {
        return evidence(owners, registers, vanillaData, LoadOrder.Signal.ABSENT, LoadOrder.Signal.ABSENT);
    }

    private static LoadOrder.Evidence evidence(
            Map<String, LoadOrder.Owner> owners,
            Set<String> registers,
            Set<String> vanillaData,
            LoadOrder.Signal absentRegistry,
            LoadOrder.Signal absentData) {
        return new LoadOrder.Evidence() {
            @Override
            public LoadOrder.Owner ownerOf(String targetClass, String ownArtifact) {
                return owners.getOrDefault(targetClass, LoadOrder.Owner.UNKNOWN);
            }

            @Override
            public LoadOrder.Signal registersIntoVanillaRegistry(String artifact) {
                return registers.contains(artifact) ? LoadOrder.Signal.PRESENT : absentRegistry;
            }

            @Override
            public LoadOrder.Signal overridesVanillaData(String artifact) {
                return vanillaData.contains(artifact) ? LoadOrder.Signal.PRESENT : absentData;
            }
        };
    }

    private static UmIr.Dependency required(String modId) {
        return new UmIr.Dependency(modId, UmIr.DependencyKind.REQUIRED, ">=1.0.0", ORIGIN);
    }

    private static UmIr.Mod mod(String modId, UmIr.Dependency... dependencies) {
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                artifact(modId),
                new UmIr.Identity(modId, "1.0.0", modId),
                List.of(),
                List.of(),
                List.of(dependencies),
                List.of());
    }

    private static UmIr.Mod modWithMixin(String modId, String targetClass) {
        return modWithMixins(modId, targetClass);
    }

    private static UmIr.Mod modWithMixins(String modId, String... targetClasses) {
        UmIr.Origin origin = new UmIr.Origin("FABRIC", modId + ".mixins.json", "/mixins/0");
        List<UmIr.InjectionTarget> targets = new ArrayList<>();
        for (String targetClass : targetClasses) {
            targets.add(new UmIr.InjectionTarget(
                    targetClass, "tick()V", UmIr.InjectionStrategy.INJECT, origin));
        }
        UmIr.MixinClass mixin = new UmIr.MixinClass(
                "com.example." + modId + ".Mixin",
                "com/example/" + modId + "/Mixin.class",
                targets,
                origin);
        UmIr.MixinConfig config = new UmIr.MixinConfig(
                modId + ".mixins.json",
                modId + ".mixins.json",
                "com.example." + modId,
                true,
                List.of(),
                List.of(mixin),
                origin);
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                artifact(modId),
                new UmIr.Identity(modId, "1.0.0", modId),
                List.of(),
                List.of(config),
                List.of(),
                List.of());
    }

    private static UmIr.Artifact artifact(String modId) {
        return new UmIr.Artifact(modId + ".jar", "0".repeat(56) + String.format("%08x", modId.hashCode()), 128L);
    }
}
