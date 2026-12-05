package dev.unimute.depend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import dev.unimute.ir.UmIr;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 「我们没看全」必须在那条拒绝的理由行里<b>一眼可见</b>。
 *
 * <p>读 {@code DEPENDENCY_UNRESOLVABLE} 的人第一反应是「模组没带吧」，而真相是「我们没看全」——
 * 这两种在日志里分不开，玩家就会把我们的债记到模组头上。所以理由行以
 * {@code inventory=incomplete} 开头，并点名这次没参与判定的两档。
 *
 * <p>唯一变量是<b>素材完整度</b>：同一份输入，素材不全 → 带标记、归加载器缺陷；
 * 素材完整 → 不带标记、归模组缺陷（那才是真的「没装」）。
 */
class DependencyUnresolvableInventoryTest {

    private static final UmIr.Origin ORIGIN =
            new UmIr.Origin("FABRIC", "needy.jar!/fabric.mod.json#/depends", "/depends/needy");

    @Test
    void incompleteInventoryNamesItselfInTheRefusal() {
        UmIr.Mod mod = mod("needy", "1.0.0", required("nowhere", null));

        LoadRefusal refusal = single(DependencyGraph.evaluate(List.of(mod)));

        assertEquals(Refusals.DEPENDENCY_UNRESOLVABLE, refusal.code(), "素材不全时不许判成模组缺依赖");
        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind());
        assertTrue(
                refusal.detail().startsWith("inventory=incomplete"),
                () -> "理由行必须以 inventory=incomplete 开头，读的人第一眼就能看出「是我们没看全」，实际: "
                        + refusal.detail());
        assertTrue(
                refusal.detail().contains("制品自带") && refusal.detail().contains("垫片"),
                () -> "还要点名这次没参与判定的两档，实际: " + refusal.detail());
    }

    @Test
    void completeInventoryDoesNotClaimAnIncompleteOne() {
        UmIr.Mod mod = mod("needy", "1.0.0", required("nowhere", null));
        DependencySources complete =
                new DependencySources(DependencySources.loadedOnly(List.of(mod)).candidates(), Map.of(), true);

        LoadRefusal refusal = single(DependencyGraph.resolve(List.of(mod), complete).verdict());

        assertEquals(DependencyGraph.CODE_DEPENDENCY_MISSING, refusal.code(), "六档都看过还找不到，那才是没装");
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
        assertFalse(
                refusal.detail().contains("inventory=incomplete"),
                () -> "素材完整时不许挂「我们没看全」的标记，否则归因就反了，实际: " + refusal.detail());
    }

    /**
     * 对照：同一份输入、只换清单完整度，两张判决行必须只差「码 / 归因 / inventory 标记」这三样。
     *
     * <p>它们的失败消息里都带出两张原文，读的人不用自己拼。
     */
    @Test
    void theOnlyVariableBetweenTheTwoRefusalsIsInventoryCompleteness() {
        UmIr.Mod mod = mod("needy", "1.0.0", required("nowhere", ">=1.0"));
        DependencySources complete =
                new DependencySources(DependencySources.loadedOnly(List.of(mod)).candidates(), Map.of(), true);

        LoadRefusal incomplete = single(DependencyGraph.evaluate(List.of(mod)));
        LoadRefusal finished = single(DependencyGraph.resolve(List.of(mod), complete).verdict());

        assertEquals(Refusals.DEPENDENCY_UNRESOLVABLE, incomplete.code());
        assertEquals(DependencyGraph.CODE_DEPENDENCY_MISSING, finished.code());
        assertTrue(
                incomplete.detail().contains("nowhere") && finished.detail().contains("nowhere"),
                () -> "两张原文都必须点名同一个缺失 id：
  incomplete=" + incomplete.detail()
                        + "
  complete=" + finished.detail());
        assertTrue(
                incomplete.detail().contains(">=1.0") && finished.detail().contains(">=1.0"),
                () -> "两张原文都必须带上声明的范围：
  incomplete=" + incomplete.detail()
                        + "
  complete=" + finished.detail());
        assertTrue(
                incomplete.detail().contains("inventory=incomplete") && !finished.detail().contains("inventory="),
                () -> "唯一变量就是清单完整度：
  incomplete=" + incomplete.detail()
                        + "
  complete=" + finished.detail());
    }

    private static LoadRefusal single(DependencyGraph.Verdict verdict) {
        DependencyGraph.Verdict.Refused refused =
                assertInstanceOf(DependencyGraph.Verdict.Refused.class, verdict, () -> "期望一条拒绝: " + verdict);
        assertEquals(1, refused.refusals().size(), () -> "期望恰好一条拒绝: " + refused.refusals());
        return refused.refusals().get(0);
    }

    private static UmIr.Dependency required(String modId, String range) {
        return new UmIr.Dependency(modId, UmIr.DependencyKind.REQUIRED, range, ORIGIN);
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
}
