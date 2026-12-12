package dev.unimute.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 渲染档：判据在 **mojmap 侧**、三查各一条码、非渲染单元不出声。
 *
 * <p>每条都带反例（把触发条件去掉，该行必须消失），否则「有一条码」与「这条码是常量」分不开。
 */
class RenderTierTest {

    private static final Set<String> REPLACING = Set.of("sodium", "iris");

    @Test
    void rendererPackageTargetIsARenderUnit() {
        RenderTier.Subject unit = new RenderTier.Subject("mod_a",
                Set.of("net/minecraft/client/renderer/GameRenderer"), true, Set.of(), false, List.of());

        List<RenderTier.Verdict> verdicts = RenderTier.classify(List.of(unit), REPLACING);

        assertTrue(verdicts.get(0).renderTarget(), "mojmap 的 client/renderer/** 必须算渲染目标");
        assertTrue(verdicts.get(0).risks().isEmpty(), "三查都成立时不许出风险行：" + verdicts.get(0).risks());
    }

    @Test
    void blaze3dPlaintextTargetIsARenderUnit() {
        RenderTier.Subject unit = new RenderTier.Subject("mod_b",
                Set.of("com/mojang/blaze3d/systems/RenderSystem"), true, Set.of(), false, List.of());

        assertTrue(RenderTier.classify(List.of(unit), REPLACING).get(0).renderTarget(),
                "blaze3d 在 jar 里是明文，按名字前缀就认得出来");
    }

    @Test
    void declaredPipelineReplacementIsARenderUnit() {
        RenderTier.Subject unit = new RenderTier.Subject("mod_c",
                Set.of("com/example/Own"), false, Set.of("sodium"), false, List.of());

        assertTrue(RenderTier.classify(List.of(unit), REPLACING).get(0).renderTarget(),
                "替换渲染管线的模组即使目标类不在渲染包里也算渲染单元");
    }

    @Test
    void ordinaryUnitGetsNoRiskLines() {
        RenderTier.Subject unit = new RenderTier.Subject("mod_d",
                Set.of("net/minecraft/world/level/Level"), false, Set.of(), true, List.of("x#y"));

        RenderTier.Verdict verdict = RenderTier.classify(List.of(unit), REPLACING).get(0);

        assertFalse(verdict.renderTarget());
        assertTrue(verdict.risks().isEmpty(), "普通单元不许被渲染风险刷屏：" + verdict.risks());
    }

    @Test
    void threadAffinityIsUnprovenWithoutTheEntryReferenceAndDisappearsWithIt() {
        RenderTier.Subject unproven = new RenderTier.Subject("mod_e",
                Set.of("net/minecraft/client/renderer/LevelRenderer"), false, Set.of(), false, List.of());
        RenderTier.Subject proven = new RenderTier.Subject("mod_e",
                Set.of("net/minecraft/client/renderer/LevelRenderer"), true, Set.of(), false, List.of());

        assertTrue(RenderTier.classify(List.of(unproven), REPLACING).get(0).risks().stream()
                        .anyMatch(line -> line.contains(PlanCodes.RENDER_THREAD_AFFINITY_UNPROVEN)),
                "没有 RenderSystem 入口证据时必须说「证不了」");
        assertTrue(RenderTier.classify(List.of(proven), REPLACING).get(0).risks().stream()
                        .noneMatch(line -> line.contains(PlanCodes.RENDER_THREAD_AFFINITY_UNPROVEN)),
                "把入口证据补上，这一行必须消失——否则它只是常量");
    }

    @Test
    void hookOrderIsUndecidedOnlyWhenTwoInjectionsShareALanding() {
        RenderTier.Subject one = new RenderTier.Subject("mod_f",
                Set.of("net/minecraft/client/renderer/LevelRenderer"), true, Set.of(), false,
                List.of("net/minecraft/client/renderer/LevelRenderer#renderLevel"));
        RenderTier.Subject two = new RenderTier.Subject("mod_g",
                Set.of("net/minecraft/client/renderer/LevelRenderer"), true, Set.of(), false,
                List.of("net/minecraft/client/renderer/LevelRenderer#renderLevel"));
        RenderTier.Subject distinct = new RenderTier.Subject("mod_g",
                Set.of("net/minecraft/client/renderer/LevelRenderer"), true, Set.of(), false,
                List.of("net/minecraft/client/renderer/LevelRenderer#renderWeather"));

        assertTrue(RenderTier.classify(List.of(one, two), REPLACING).get(0).risks().stream()
                        .anyMatch(line -> line.contains(PlanCodes.RENDER_HOOK_ORDER_UNDECIDED)),
                "同一渲染落点两条注入且都没声明优先级：先后定不了");
        assertTrue(RenderTier.classify(List.of(one, distinct), REPLACING).get(0).risks().stream()
                        .noneMatch(line -> line.contains(PlanCodes.RENDER_HOOK_ORDER_UNDECIDED)),
                "落点不同就不该报顺序未定");
    }

    @Test
    void initializerTouchingMemberIsFlagged() {
        RenderTier.Subject unit = new RenderTier.Subject("mod_h",
                Set.of("net/minecraft/client/renderer/GameRenderer"), true, Set.of(), true, List.of());

        assertTrue(RenderTier.classify(List.of(unit), REPLACING).get(0).risks().stream()
                        .anyMatch(line -> line.contains(PlanCodes.RENDER_INIT_ORDER_UNPROVEN)),
                "新增成员可能被 <clinit> 触发时要报时序未证");
    }

    @Test
    void coverageLineSaysKnownOnlyWithMeasuredNumbers() {
        String line = RenderTier.coverageLine(590, "HostClassIndex+mapping-table", 3);

        assertTrue(line.contains("coverage=known-only"), line);
        assertTrue(line.contains("classes=590"), line);
        assertTrue(line.contains("entry-members=6"), "入口成员数必须与名单一致：" + line);
        assertTrue(line.contains("render-units=3"), line);
        assertEquals(6, RenderTier.THREAD_ENTRY_MEMBERS.size(), "名单本身必须是 6 条（实测 RenderSystem 上那 6 个）");
    }
}
