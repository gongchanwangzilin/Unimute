package dev.unimute.plan;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 三查的每个分支都必须至少分过一次类：唯一变量是那一个事实，其余输入不动。
 *
 * <p>来由：{@code LoaderPipeline} 曾经把这两个事实写成常量 {@code false}，于是
 * {@code RENDER_INIT_ORDER_UNPROVEN} 永远不会产出（一条从没分类过的判决路径），
 * 而 {@code RENDER_THREAD_AFFINITY_UNPROVEN} 的「不报」一侧也永远走不到。
 * 现在两个事实都从 IR 的真实注入目标算出来，这两条用例就是它们的正向/反向证据。
 */
class RenderTierBranchReachabilityTest {

    private static RenderTier.Subject subject(String unit, boolean threadNamed, boolean clinit, List<String> landings) {
        return new RenderTier.Subject(unit,
                Set.of("net/minecraft/client/renderer/GameRenderer"), threadNamed, Set.of(), clinit, landings);
    }

    private static List<String> risksOf(RenderTier.Subject one) {
        return RenderTier.classify(List.of(one), Set.of()).get(0).risks();
    }

    @Test
    void clinitLandingProducesTheInitOrderRow() {
        List<String> risks = risksOf(subject("mod_a", true, true, List.of("net/minecraft/client/renderer/GameRenderer#<clinit>()V")));

        assertTrue(risks.stream().anyMatch(line -> line.startsWith(PlanCodes.RENDER_INIT_ORDER_UNPROVEN)),
                "落在 <clinit> 上必须产初始化时序行：" + risks);
    }

    @Test
    void namingTheThreadEntrySuppressesTheAffinityRow() {
        List<String> quiet = risksOf(subject("mod_a", true, false, List.of("net/minecraft/client/renderer/GameRenderer#render(FJ)V")));
        List<String> loud = risksOf(subject("mod_a", false, false, List.of("net/minecraft/client/renderer/GameRenderer#render(FJ)V")));

        assertFalse(quiet.stream().anyMatch(line -> line.startsWith(PlanCodes.RENDER_THREAD_AFFINITY_UNPROVEN)),
                "点名了线程入口成员就不报线程亲和（这是「不报」那一侧的唯一走法）：" + quiet);
        assertTrue(loud.stream().anyMatch(line -> line.startsWith(PlanCodes.RENDER_THREAD_AFFINITY_UNPROVEN)),
                "没点名就必须报：" + loud);
    }

    @Test
    void duplicatedLandingKeyIsTheOnlyWayToTheHookOrderRow() {
        RenderTier.Subject one = subject("mod_a", true, false, List.of("net/minecraft/client/renderer/GameRenderer#render(FJ)V"));
        RenderTier.Subject two = subject("mod_b", true, false, List.of("net/minecraft/client/renderer/GameRenderer#render(FJ)V"));
        RenderTier.Subject alone = subject("mod_c", true, false, List.of("net/minecraft/client/renderer/GameRenderer#render(FJ)V"));

        List<String> shared = RenderTier.classify(List.of(one, two), Set.of()).get(0).risks();
        List<String> single = RenderTier.classify(List.of(alone), Set.of()).get(0).risks();

        assertTrue(shared.stream().anyMatch(line -> line.startsWith(PlanCodes.RENDER_HOOK_ORDER_UNDECIDED)),
                "同一落点两条注入且无优先级 → hook 顺序未定：" + shared);
        assertFalse(single.stream().anyMatch(line -> line.startsWith(PlanCodes.RENDER_HOOK_ORDER_UNDECIDED)),
                "独占落点不报 hook 顺序：" + single);
    }
}
