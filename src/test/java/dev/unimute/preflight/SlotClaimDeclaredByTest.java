package dev.unimute.preflight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.IrFixtures;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 判重键必须带上「哪条 Mixin 声明的」这一列。
 *
 * <p>同一个模组里两个不同的 Mixin 类注入同一个成员是合法写法（appleskin 就有一个成员被两条 Mixin 各注入一次）。
 * 判重键只有 {@code slot|modId} 时，这两条主张四项全同，会被下游判成「重复条目」把整个制品拒掉——
 * 那是误杀，不是冲突。所以 {@code declaredBy} 一列既不能缺，也不能是空串：空串会让键退化回原样，
 * 误杀照旧，而报表上看不出差别。
 */
class SlotClaimDeclaredByTest {

    private static final String SLOT = IrFixtures.MINECRAFT + "#" + IrFixtures.TICK;

    private final MixinPreflight preflight = new MixinPreflight();

    @Test
    void twoMixinsOfTheSameModDeclaringOneMemberCarryDifferentDeclaredBy() {
        UmIr.Mod mod = mod(
                mixinClass("FirstMixin"),
                mixinClass("SecondMixin"));

        MixinPreflight.Result.Accepted accepted = assertInstanceOf(
                MixinPreflight.Result.Accepted.class,
                preflight.check(List.of(mod), IrFixtures.registryContaining(Set.of(SLOT), UmIr.Side.CLIENT)));

        List<MixinPreflight.SlotClaim> claims = accepted.plan().bySlot().get(SLOT);

        assertEquals(2, claims.size(), "两条来自不同 Mixin 的主张都要留在计划里");
        assertEquals(
                List.of("com.example.mixin.FirstMixin", "com.example.mixin.SecondMixin"),
                claims.stream().map(MixinPreflight.SlotClaim::declaredBy).sorted().toList(),
                "declaredBy 必须是声明者的 Mixin 类名，两条不许相同——判重键靠它区分");
        assertEquals(
                List.of("examplemod", "examplemod"),
                claims.stream().map(MixinPreflight.SlotClaim::modId).sorted().toList(),
                "同一个模组 id 是这两条的区别所在的反面：只在 modId 上它们是相同的");
    }

    @Test
    void blankDeclaredByIsRejectedInsteadOfSilentlyDegradingTheKey() {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class, () ->
                new MixinPreflight.SlotClaim(
                        "examplemod",
                        IrFixtures.MINECRAFT,
                        IrFixtures.TICK,
                        UmIr.InjectionStrategy.OVERWRITE,
                        UmIr.Side.BOTH,
                        new UmIr.Origin("FABRIC", "examplemod.mixins.json", "/mixins/0"),
                        "  "));

        assertEquals(true, thrown.getMessage().contains("declaredBy"), thrown.getMessage());
    }

    // ------------------------------------------------------------ 样本构造

    private static UmIr.MixinClass mixinClass(String simpleName) {
        return new UmIr.MixinClass(
                "com.example.mixin." + simpleName,
                "com/example/mixin/" + simpleName + ".class",
                UmIr.Side.BOTH,
                List.of(IrFixtures.target(IrFixtures.MINECRAFT, IrFixtures.TICK, UmIr.InjectionStrategy.OVERWRITE)),
                new UmIr.Origin("FABRIC", "examplemod.mixins.json", "/mixins/0"));
    }

    private static UmIr.Mod mod(UmIr.MixinClass... classes) {
        UmIr.Origin origin = new UmIr.Origin("FABRIC", "examplemod.mixins.json", "/mixins/0");
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                new UmIr.Artifact("examplemod.jar", "0".repeat(64), 128L),
                new UmIr.Identity("examplemod", "1.0.0", null),
                List.of(),
                List.of(new UmIr.MixinConfig(
                        "examplemod.mixins.json",
                        "examplemod.mixins.json",
                        "com.example.mixin",
                        true,
                        List.of(),
                        List.of(classes),
                        origin)),
                List.of(),
                List.of());
    }
}
