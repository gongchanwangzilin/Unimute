package dev.unimute.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 渲染档是**分档标记**，不是判决依据：同一份争用，唯一变量是 owner 在不在渲染包里。
 *
 * <p>两条用例合起来证明三件事：① 渲染档会产风险行；② 它**不改变改名结论**（同一格该改谁，与是不是渲染包无关）；
 * ③ 只产风险行时缺口/判决那两栏不变——将来谁把它并进 {@code gaps}，第二条断言就会红。
 */
class MemberNamespacePlanRenderTest {

    private static MemberAddition addition(String unit, int rank, String owner, String name) {
        return new MemberAddition(unit, unit + ".jar", unit + "@1.0#aaaaaaaaaaaa", rank,
                new MemberKey(owner, name, "I", MemberKey.Kind.FIELD), unit + "#handler", true);
    }

    @Test
    void renderOwnerInConflictProducesARiskRowWithoutChangingTheRename(@TempDir Path dir) {
        List<MemberAddition> render = List.of(
                addition("mod_a", 0, "net/minecraft/client/renderer/GameRenderer", "counter"),
                addition("mod_b", 1, "net/minecraft/client/renderer/GameRenderer", "counter"));
        List<MemberAddition> ordinary = List.of(
                addition("mod_a", 0, "net/minecraft/world/level/Level", "counter"),
                addition("mod_b", 1, "net/minecraft/world/level/Level", "counter"));

        MemberNamespacePlan.Decision renderDecision = MemberNamespacePlan.decide("rules-1", render, dir);
        MemberNamespacePlan.Decision ordinaryDecision = MemberNamespacePlan.decide("rules-1", ordinary, dir);

        // 比的是「谁被改成什么」，不是整张 map：两边的 owner 本来就不同（那是这一条的变量）。
        assertEquals(ordinaryDecision.renames().values().stream().toList(),
                renderDecision.renames().values().stream().toList(),
                "渲染档不许改变改名结论：同一格该改谁、改成什么，与 owner 是不是渲染包无关");
        assertEquals(1, MemberNamespacePlan.renderRisks(render).size(), "渲染包里的争用要产一行风险");
        assertTrue(MemberNamespacePlan.renderRisks(ordinary).isEmpty(),
                "普通包不许产渲染风险行——那会把 normal 制品推进风险栏");
        assertEquals(3, MemberNamespacePlan.renderRisks(render).get(0).queries().size(),
                "三查各自一条自报假阴性");
    }

    @Test
    void singleSidedRenderAdditionProducesNoRisk(@TempDir Path dir) {
        List<MemberAddition> single = List.of(
                addition("mod_a", 0, "com/mojang/blaze3d/systems/RenderSystem", "marker"));

        assertTrue(MemberNamespacePlan.renderRisks(single).isEmpty(),
                "只有一方新增（没有争用）时不该产风险行：渲染档说的是「争用会改到渲染路径」");
    }
    @Test
    void printedRiskLinesCarryTheThreeExistingCodesInFixedOrder() {
        List<MemberAddition> render = List.of(
                addition("mod_a", 0, "net/minecraft/client/renderer/GameRenderer", "counter"),
                addition("mod_b", 1, "net/minecraft/client/renderer/GameRenderer", "counter"));

        List<MemberNamespacePlan.RenderRiskLine> lines = MemberNamespacePlan.renderRiskLines(render);

        assertEquals(3, lines.size(), "一个渲染落点摊成三行：三查各一行");
        assertEquals(PlanCodes.RENDER_THREAD_AFFINITY_UNPROVEN, lines.get(0).code(), "第一行是线程亲和");
        assertEquals(PlanCodes.RENDER_INIT_ORDER_UNPROVEN, lines.get(1).code(), "第二行是初始化时序");
        assertEquals(PlanCodes.RENDER_HOOK_ORDER_UNDECIDED, lines.get(2).code(), "第三行是 hook 顺序");
        for (MemberNamespacePlan.RenderRiskLine line : lines) {
            assertTrue(line.text().startsWith("render=1 owner=net/minecraft/client/renderer/GameRenderer"),
                    "每行都要点出落点，玩家才找得到：" + line.text());
            assertTrue(line.text().contains("看不到"), "每行都要自报看不到什么：" + line.text());
        }
    }

    @Test
    void printedRiskLinesDoNotTouchTheGapCount(@TempDir Path dir) {
        List<MemberAddition> render = List.of(
                addition("mod_a", 0, "net/minecraft/client/renderer/GameRenderer", "counter"),
                addition("mod_b", 1, "net/minecraft/client/renderer/GameRenderer", "counter"));

        MemberNamespacePlan.Decision decision = MemberNamespacePlan.decide("rules-1", render, dir);

        // 印刷面只展示：产了 3 行风险，判决那一栏仍然只有本来的那条改名，没有多出任何拒绝。
        assertEquals(3, MemberNamespacePlan.renderRiskLines(render).size(), "三行风险");
        assertEquals(1, decision.renames().size(), "改名结论只有一条，风险行不额外产改名");
        assertTrue(decision.ledger().stream().noneMatch(line -> line.contains("GAP")),
                "风险行不许写进缺口台账：" + decision.ledger());
    }
}
