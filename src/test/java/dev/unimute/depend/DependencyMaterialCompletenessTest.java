package dev.unimute.depend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 同一份制品、同一个「依赖真的没装」，素材完整度是<b>唯一变量</b>，结论必须跟着它翻。
 *
 * <p>为什么要一条用例把两个方向钉在一起：这两档此前由两份不同的用例各自把着
 * （{@code DependencyGraphTest} 断「依赖缺失是模组的事」、{@code DependencyTierVisibilityTest} 断
 * 「素材不全是我方债」），而它们用的是<b>同一次调用</b> {@code evaluate(List)}——于是它们互相矛盾，
 * 谁是错的看不出来。真正的判据是 {@link DependencySources#allTiers()}：素材里有没有第 3 档（制品自带 / JiJ）
 * 与第 5 档（垫片）。所以这里用同一份制品，只换素材，两个出口各断一次。
 *
 * <p>两个方向的断言选法也是判据的一部分：
 *
 * <ul>
 *   <li>素材不全那一档只断 <b>kind</b>（{@link FailureKind#LOADER_DEFECT}）而不断具体码——「我们没看全」这条债
 *       当前可能带着 {@code DEPENDENCY_UNRESOLVABLE}，也可能被归因门槛改写成 {@code ATTRIBUTION_UNPROVEN}；
 *       两种都属于我方，而把码钉死会让这条用例在归因口径修正时无意义地红一次；</li>
 *   <li>素材完整那一档把码与 kind 一起钉死（{@code DEPENDENCY_MISSING} / {@link FailureKind#MOD_DEFECT}），
 *       因为「六档都看过还找不到」只有这一种意思。</li>
 * </ul>
 *
 * <p>它同时防住一种安静的退化：谁把 {@link DependencyGraph#evaluate(List)} 改成默认按完整素材求值，
 * 第一条断言（我方债）就会红——因为那时它会给 {@code MOD_DEFECT}。反过来，谁把素材完整那条路
 * 也降级成我方债，第二条就会红。
 */
class DependencyMaterialCompletenessTest {

    private static final UmIr.Origin ORIGIN =
            new UmIr.Origin("FABRIC", "needy.jar!/fabric.mod.json#/depends", "/depends/needy");

    @Test
    void incompleteMaterialIsOurDebtWhileTheSameArtifactIsAModDefectOnCompleteMaterial() {
        UmIr.Mod mod = mod("needy", "1.0.0", "FABRIC", required("nowhere", null));

        LoadRefusal onIncompleteMaterial = singleRefusal(DependencyGraph.evaluate(List.of(mod)));
        DependencySources complete =
                new DependencySources(DependencySources.loadedOnly(List.of(mod)).candidates(), Map.of(), true);
        LoadRefusal onCompleteMaterial =
                singleRefusal(DependencyGraph.resolve(List.of(mod), complete).verdict());

        assertEquals(
                FailureKind.LOADER_DEFECT,
                onIncompleteMaterial.kind(),
                "素材里没有夹带与垫片两档时「找不到」只说明我们没看，不许记成模组的事: " + onIncompleteMaterial);
        assertNotEquals(
                DependencyGraph.CODE_DEPENDENCY_MISSING,
                onIncompleteMaterial.code(),
                "素材不全时给「依赖缺失」等于替自己的视野缺口找替罪羊: " + onIncompleteMaterial);

        assertEquals(
                DependencyGraph.CODE_DEPENDENCY_MISSING,
                onCompleteMaterial.code(),
                "六档都看过还找不到，那才是「依赖没装」: " + onCompleteMaterial);
        assertEquals(FailureKind.MOD_DEFECT, onCompleteMaterial.kind(), "缺依赖是制品侧的事实: " + onCompleteMaterial);

        assertNotEquals(
                onIncompleteMaterial.kind(),
                onCompleteMaterial.kind(),
                "唯一变量是素材完整度，两个出口的归属必须真的不同，否则这条判据是常量");
    }

    @Test
    void theIncompleteMaterialRefusalNamesTheTwoTiersItDidNotLookAt() {
        UmIr.Mod mod = mod("needy", "1.0.0", "FABRIC", required("nowhere", null));

        LoadRefusal refusal = singleRefusal(DependencyGraph.evaluate(List.of(mod)));

        assertTrue(
                refusal.detail().contains("制品自带") && refusal.detail().contains("垫片"),
                "证据行必须点名这次没参与判定的两档，否则读者无从复核「我们没看」与「它没带」: " + refusal.detail());
        assertTrue(
                refusal.detail().contains("nowhere"),
                "证据行必须点名缺的是哪一个 id: " + refusal.detail());
    }

    @Test
    void aBundledCopyOfTheSameDependencyMakesTheCompleteMaterialAccept() {
        UmIr.Mod mod = mod("needy", "1.0.0", "FABRIC", required("nowhere", null));
        DependencySources.Candidate holder =
                new DependencySources.Candidate("needy.jar", "fabric", "needy", "1.0.0", Map.of("nowhere", "1.0.0"));
        DependencySources withBundle = new DependencySources(List.of(holder), Map.of(), true);

        DependencyGraph.Outcome outcome = DependencyGraph.resolve(List.of(mod), withBundle);

        assertInstanceOf(
                DependencyGraph.Verdict.Accepted.class,
                outcome.verdict(),
                () -> "夹带里带着的依赖必须解得开——这正是「不许拿空表冒充满载」那一侧: " + outcome.verdict());
        assertEquals(
                DependencyGraph.Tier.NESTED,
                outcome.resolutions().get(0).tier(),
                "解析档位要记成「制品自带」，报表据此看得出是谁提供的");
    }

    private static LoadRefusal singleRefusal(DependencyGraph.Verdict verdict) {
        DependencyGraph.Verdict.Refused refused =
                assertInstanceOf(DependencyGraph.Verdict.Refused.class, verdict, verdict::toString);
        assertEquals(1, refused.refusals().size(), () -> "期望恰好一条拒绝: " + refused.refusals());
        return refused.refusals().get(0);
    }

    private static UmIr.Dependency required(String modId, String range) {
        return new UmIr.Dependency(modId, UmIr.DependencyKind.REQUIRED, range, ORIGIN);
    }

    private static UmIr.Mod mod(String modId, String version, String loader, UmIr.Dependency... dependencies) {
        return new UmIr.Mod(
                UmIr.VERSION,
                loader,
                UmIr.Side.BOTH,
                new UmIr.Artifact(modId + ".jar", "0".repeat(56) + String.format("%08x", modId.hashCode()), 128L),
                new UmIr.Identity(modId, version, null),
                List.of(),
                List.of(),
                List.of(dependencies),
                List.of());
    }
}
