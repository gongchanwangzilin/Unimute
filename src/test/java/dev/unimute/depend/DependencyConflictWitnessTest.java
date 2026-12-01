package dev.unimute.depend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 冲突的「最小见证」必须能重算，而不是一句恒真的断言。
 *
 * <p>此前 {@code conflictIsWitnessed} 写的是 {@code byModId.containsKey(memberModId)}——查「它在不在集合里」。
 * 而它的两个入参本来就是从 {@code byModId} 取出来的成员，所以**恒真**：见证永远成立，等于没有见证。
 * 这与「两档归因路径从不触发」是同一种病：判据存在、分支存在、永远走同一边。
 *
 * <p>两条方向都要有，唯一变量是见证的算法本身：正常的两方冲突见证成立（照旧拒）；
 * 模组把 BREAKS 指向自己时单侧就成立（见证不成立，冲突判据当场拒绝产出这条记录）。
 */
class DependencyConflictWitnessTest {

    @Test
    void twoModConflictIsWitnessedAndRefused() {
        UmIr.Mod strict = mod("strict", "1.0.0", breakOn("other", "[1.0,2.0)"));
        UmIr.Mod other = mod("other", "1.5.0");

        LoadRefusal refusal = singleRefusal(List.of(strict, other));

        assertEquals(DependencyGraph.CODE_DEPENDENCY_CONFLICT, refusal.code());
        assertTrue(
                refusal.detail().contains("最小冲突集"),
                "见证成立才按冲突拒，detail 要写清这是最小冲突集: " + refusal.detail());
    }

    @Test
    void selfDirectedBreakIsNotAWitnessedConflict() {
        UmIr.Mod ouroboros = mod("ouroboros", "1.0.0", breakOn("ouroboros", null));

        IllegalStateException thrown = assertThrows(
                IllegalStateException.class,
                () -> DependencyGraph.evaluate(List.of(ouroboros)),
                "BREAKS 指向自己时，单元素子集就已经命中——见证不成立，不许当成两个模组撞车");

        assertTrue(thrown.getMessage().contains("见证不成立"), thrown.getMessage());
    }

    private static LoadRefusal singleRefusal(List<UmIr.Mod> mods) {
        DependencyGraph.Verdict verdict = DependencyGraph.evaluate(mods);
        DependencyGraph.Verdict.Refused refused =
                assertInstanceOf(DependencyGraph.Verdict.Refused.class, verdict, () -> "期望被拒: " + verdict);
        assertEquals(1, refused.refusals().size(), () -> "期望恰好一条拒绝: " + refused.refusals());
        return refused.refusals().get(0);
    }

    private static UmIr.Dependency breakOn(String modId, String range) {
        return new UmIr.Dependency(modId, UmIr.DependencyKind.BREAKS, range, ORIGIN);
    }

    private static UmIr.Mod mod(String modId, String version, UmIr.Dependency... dependencies) {
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                new UmIr.Artifact(modId + ".jar", "0".repeat(56) + String.format("%08x", modId.hashCode()), 128L),
                new UmIr.Identity(modId, version, null),
                List.of(),
                List.of(),
                List.of(dependencies),
                List.of());
    }

    private static final UmIr.Origin ORIGIN =
            new UmIr.Origin("FABRIC", "fabric.mod.json", "/breaks/strict");
}
