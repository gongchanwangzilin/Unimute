package dev.unimute.host.arbitration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 内容模型：只出内容、不出排版；选项数量、默认展开深度、文件名清单、ASCII 硬闸。
 *
 * <p>模型里不许出现分隔线、光标、列宽补齐——那是 L6 窗口的事。这里断言它<b>没有</b>这些形态，
 * 因为「谁出内容、谁出显示」这条边界退回去的方式，就是有人图省事把排版又写回模型里。
 */
class LaunchChoiceModelTest {

    private static ArbitrationFinding familyFinding(int dependents) {
        List<DependencyClosure.Node> leaves = new java.util.ArrayList<>();
        for (int index = 0; index < dependents; index++) {
            leaves.add(new DependencyClosure.Node(
                    2,
                    "addon" + index,
                    "addon" + index + ".jar",
                    List.of(new DependencyClosure.Node(3, "leaf" + index, "leaf" + index + ".jar", List.of()))));
        }
        DependencyClosure.Node rootB = new DependencyClosure.Node(1, "embeddium", "embeddium.jar", leaves);
        DependencyClosure.Closure closureB = new DependencyClosure.Closure(
                List.of("embeddium"), List.of(rootB), Map.of(1, List.of("embeddium")), false, List.of());
        DependencyClosure.Node rootA = new DependencyClosure.Node(1, "sodium", "sodium.jar", List.of());
        DependencyClosure.Closure closureA = new DependencyClosure.Closure(
                List.of("sodium"), List.of(rootA), Map.of(1, List.of("sodium")), false, List.of());
        return new ArbitrationFinding(
                ArbitrationFinding.Kind.FAMILY_EXCLUSIVE,
                CompatFamilies.Severity.CRITICAL,
                "render-backend",
                "Only one render-backend can load: sodium, embeddium.",
                "Each of them replaces the same part of the game.",
                List.of("member=sodium", "member=embeddium"),
                "Choose the one you want to keep.",
                dev.unimute.failure.AttributionTable.Debt.MOD_CONFLICT,
                List.of(
                        new ArbitrationFinding.Side("a", "sodium", List.of("sodium"), List.of("sodium.jar"), closureA),
                        new ArbitrationFinding.Side("b", "embeddium", List.of("embeddium"), List.of("embeddium.jar"), closureB)),
                ArbitrationFinding.Options.CHOOSE_ONE,
                "fp123");
    }

    @Test
    void chooseOneOffersThreeOptions() {
        LaunchChoiceModel model = new LaunchChoiceModel(familyFinding(3));

        assertEquals(3, model.optionCount(), "选 A / 选 B / 两个都不启用");
        assertEquals(List.of("a", "b", "none"), model.options().stream().map(LaunchChoiceModel.Option::id).toList());
        assertEquals(3, model.decisions().size());
    }

    @Test
    void indexFromTheWindowMapsToADecisionWithoutMovingTheHighlight() {
        LaunchChoiceModel model = new LaunchChoiceModel(familyFinding(2));

        ArbitrationDecision second = model.decisionAt(1);
        assertEquals("b", second.chose());
        assertEquals(-1, model.selectedOption(), "decisionAt 不许移动当前高亮，也不许预先高亮某项：窗口只回下标");

        assertThrows(IllegalArgumentException.class, () -> model.decisionAt(-1),
                "「窗口关了」不是一个可落盘的选择，不许被折成第一个选项");
        assertThrows(IllegalArgumentException.class, () -> model.decisionAt(model.optionCount()));
    }

    @Test
    void linesCarryNoLayout() {
        LaunchChoiceModel model = new LaunchChoiceModel(familyFinding(2));

        for (String line : model.lines()) {
            assertFalse(line.contains("====="), "分隔线是显示层的事：" + line);
            assertFalse(line.startsWith(">"), "光标是显示层的事：" + line);
            assertFalse(line.contains(" | "), "两栏排版是显示层的事：" + line);
        }
        assertTrue(model.lines().get(0).startsWith("Unimute: CRITICAL - "), model.lines().get(0));
    }

    @Test
    void linesAreAsciiOnly() {
        LaunchChoiceModel model = new LaunchChoiceModel(familyFinding(1));

        for (String line : model.lines()) {
            for (char c : line.toCharArray()) {
                assertTrue(c <= 0x7E, "早期界面只许 ASCII，出现 " + (int) c + " 就是方框：" + line);
            }
        }
    }

    @Test
    void defaultDepthIsTwoLevelsAndFoldsTheRest() {
        LaunchChoiceModel model = new LaunchChoiceModel(familyFinding(2));
        assertEquals(2, model.expandedDepth());

        List<String> rows = model.treeRows(model.finding().sides().get(1));
        assertTrue(rows.stream().anyMatch(row -> row.startsWith("L1")), rows.toString());
        assertTrue(rows.stream().anyMatch(row -> row.startsWith("L2") && row.contains("more")),
                "默认只展开两层，第三层折起来要说清还有几个：" + rows);
        assertFalse(rows.stream().anyMatch(row -> row.startsWith("L3")), "折叠的那层不许出现在行里：" + rows);

        model.expand();
        assertEquals(3, model.expandedDepth());
        assertTrue(model.treeRows(model.finding().sides().get(1)).stream()
                        .anyMatch(row -> row.startsWith("L3")),
                "展开后第三层可见");
        model.collapse();
        assertEquals(2, model.expandedDepth());
    }

    @Test
    void optionLineNamesTheFilesItWouldMove() {
        LaunchChoiceModel model = new LaunchChoiceModel(familyFinding(2));
        LaunchChoiceModel.Option option = model.options().get(0);

        String line = model.optionLine(option);

        assertTrue(line.startsWith("Keep sodium - moves 5 files: "), line);
        assertTrue(line.contains("embeddium.jar") && line.contains("addon0.jar"), "要列出文件名：" + line);
    }

    @Test
    void longFileListsAreTruncatedWithACount() {
        ArbitrationFinding finding = familyFinding(8);
        LaunchChoiceModel model = new LaunchChoiceModel(finding);

        String line = model.optionLine(model.options().get(0));

        assertTrue(line.contains("... and"), "超过 5 个要写清还有多少：" + line);
    }

    @Test
    void confirmCarriesTheDisabledArtifactsOfTheHighlightedOption() {
        LaunchChoiceModel model = new LaunchChoiceModel(familyFinding(2));
        model.selectOption(0);

        ArbitrationDecision decision = model.confirm();

        assertEquals("a", decision.chose());
        assertEquals(List.of("addon0.jar", "addon1.jar", "embeddium.jar", "leaf0.jar", "leaf1.jar"),
                decision.disabledArtifacts(), "留 A 就要把 B 和依赖 B 的一起移走");
        assertEquals("fp123", decision.fingerprint());
        assertEquals(ArbitrationFinding.Kind.FAMILY_EXCLUSIVE, decision.kind());
    }

    @Test
    void keepItOrKeepGameplayHasExactlyTwoOptions() {
        DependencyClosure.Closure affected = new DependencyClosure.Closure(
                List.of("alpha"), List.of(new DependencyClosure.Node(1, "alpha", "a.jar", List.of())),
                Map.of(1, List.of("alpha")), false, List.of());
        DependencyClosure.Closure it = new DependencyClosure.Closure(
                List.of("sodium"), List.of(new DependencyClosure.Node(1, "sodium", "sodium.jar", List.of())),
                Map.of(1, List.of("sodium")), false, List.of());
        ArbitrationFinding impact = new ArbitrationFinding(
                ArbitrationFinding.Kind.GLOBAL_IMPACT,
                CompatFamilies.Severity.CRITICAL,
                "sodium.jar",
                "sodium.jar rewrites 6 shared targets.",
                "Everything that touches those targets is rewritten under its feet.",
                List.of("affected_mods=1"),
                "Keep it or keep your gameplay.",
                dev.unimute.failure.AttributionTable.Debt.MOD_CONFLICT,
                List.of(
                        new ArbitrationFinding.Side("it", "sodium", List.of("sodium"), List.of("sodium.jar"), it),
                        new ArbitrationFinding.Side("gameplay", "affected mods (1)", List.of("alpha"), List.of("a.jar"), affected)),
                ArbitrationFinding.Options.KEEP_IT_OR_GAMEPLAY,
                "fpImpact");

        LaunchChoiceModel model = new LaunchChoiceModel(impact);

        assertEquals(List.of("it", "gameplay"), model.options().stream().map(LaunchChoiceModel.Option::id).toList(),
                "只有两个选项，没有「都留，先跑跑看」");
        assertEquals(List.of("sodium.jar"), model.options().get(1).disabledArtifacts());
    }

    @Test
    void warningAndBlockedFindingsDoNotOpenAChoice() {
        ArbitrationFinding warning = new ArbitrationFinding(
                ArbitrationFinding.Kind.FAMILY_WARNING,
                CompatFamilies.Severity.WARNING,
                "recipe-viewer",
                "what",
                "why",
                List.of(),
                "remedy",
                dev.unimute.failure.AttributionTable.Debt.MOD_CONFLICT,
                List.of(new ArbitrationFinding.Side("a", "jei", List.of("jei"), List.of("jei.jar"),
                        DependencyClosure.dependents(List.of("jei"), List.of()))),
                ArbitrationFinding.Options.WARN_ONLY,
                "fpw");

        assertFalse(LaunchChoiceModel.needsChoice(warning));
        assertThrows(IllegalArgumentException.class, () -> new LaunchChoiceModel(warning));
    }

    @Test
    void summaryLinesListEverythingBeforeChoosing() {
        Arbitrator.Result result = Arbitrator.evaluate(new Arbitrator.Case(
                List.of(),
                new CompatFamilies.Rules(List.of(), new CompatFamilies.GlobalImpact(5, CompatFamilies.Severity.CRITICAL), "", List.of()),
                Map.of(),
                InjectionSurface.Scope.none(),
                DomainLedger.Ledger.absent("x"),
                List.of()));

        List<String> lines = LaunchChoiceModel.summaryLines(result);

        assertEquals("Unimute - conflict check before launch", lines.get(0));
        assertTrue(lines.stream().anyMatch(line -> line.contains("No conflicts detected")), lines.toString());
        assertEquals("Nothing is loaded until you decide.", lines.get(lines.size() - 1));
    }

    @Test
    void theLastOptionCountLinesAreTheOptions() {
        LaunchChoiceModel model = new LaunchChoiceModel(familyFinding(2));

        List<String> lines = model.lines();
        List<String> tail = lines.subList(lines.size() - model.optionCount(), lines.size());

        assertEquals(model.options().stream().map(LaunchChoiceModel.Option::label).toList(), tail,
                "窗口按下标取的是尾部 optionCount 行：尾部不是选项，选项就会错位到说明行上");
    }

    @Test
    void confirmBeforeChoosingIsRefusedNotFoldedIntoTheFirstOption() {
        LaunchChoiceModel model = new LaunchChoiceModel(familyFinding(2));

        assertThrows(IllegalStateException.class, model::confirm,
                "默认高亮 0 会把一次「没选」变成「选了第一项」，那是替玩家挑边");
    }
}
