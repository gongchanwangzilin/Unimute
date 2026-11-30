package dev.unimute.boot.launchchoice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.host.arbitration.ArbitrationDecision;
import dev.unimute.host.arbitration.ArbitrationFinding;
import dev.unimute.host.arbitration.Arbitrator;
import dev.unimute.host.arbitration.CompatFamilies;
import dev.unimute.host.arbitration.DependencyClosure;
import dev.unimute.host.arbitration.DomainLedger;
import dev.unimute.host.arbitration.InjectionSurface;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * 选择界面模型：两侧并排、默认展开两层、选项数量、只有 ASCII、决定带走的移出清单。
 *
 * <p>这里没有一行 GL 调用，所以停跑令期间也能验证界面逻辑；绘制归 L6，接线只有一处。
 */
class LaunchChoiceScreenTest {

    private static ArbitrationFinding familyFinding(int dependents) {
        List<DependencyClosure.Node> leaves = new java.util.ArrayList<>();
        for (int index = 0; index < dependents; index++) {
            leaves.add(new DependencyClosure.Node(
                    2,
                    "addon" + index,
                    "addon" + index + ".jar",
                    List.of(new DependencyClosure.Node(
                            3, "leaf" + index, "leaf" + index + ".jar", List.of()))));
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
                "Only one render backend can load: sodium, embeddium.",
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
        LaunchChoiceScreen screen = new LaunchChoiceScreen(familyFinding(3));

        assertEquals(3, screen.options().size(), "选 A / 选 B / 两个都不启用");
        assertEquals(List.of("a", "b", "none"), screen.options().stream().map(LaunchChoiceScreen.Option::id).toList());
    }

    @Test
    void defaultDepthIsTwoLevels() {
        LaunchChoiceScreen screen = new LaunchChoiceScreen(familyFinding(2));
        assertEquals(2, screen.expandedDepth());

        List<String> lines = screen.render(122);
        assertTrue(lines.stream().anyMatch(line -> line.contains("L1")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("L2")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("folded")), "默认只展开两层，第三层折叠");
        assertTrue(lines.stream().anyMatch(line -> line.contains("(1 file)")),
                "文件数就说文件数，别写「jar」让玩家以为是模组数：" + lines);
        int moves = screen.options().get(screen.selectedOption()).disabledArtifacts().size();
        assertTrue(lines.stream().anyMatch(line -> line.contains("(moves " + moves + " files)")),
                "移出清单要写清是几个文件：" + lines);
        assertTrue(lines.stream().anyMatch(line -> line.trim().startsWith("- ")),
                "要让玩家看见移的是哪几个文件：" + lines);
        assertTrue(lines.stream().anyMatch(line -> line.contains("manifest.json")),
                "恢复入口必须出现在界面上：" + lines);

        screen.expand();
        assertEquals(3, screen.expandedDepth());
        screen.collapse();
        assertEquals(2, screen.expandedDepth());
    }

    @Test
    void renderIsAsciiOnly() {
        LaunchChoiceScreen screen = new LaunchChoiceScreen(familyFinding(1));

        for (String line : screen.render(100)) {
            for (char c : line.toCharArray()) {
                assertTrue(c <= 0x7E, "早期界面只许 ASCII，出现 " + (int) c + " 就是方框：" + line);
            }
        }
    }

    @Test
    void confirmCarriesTheDisabledArtifactsOfTheHighlightedOption() {
        LaunchChoiceScreen screen = new LaunchChoiceScreen(familyFinding(2));
        screen.selectOption(0);

        ArbitrationDecision decision = screen.confirm();

        assertEquals("a", decision.chose());
        assertEquals(List.of("addon0.jar", "addon1.jar", "embeddium.jar", "leaf0.jar", "leaf1.jar"),
                decision.disabledArtifacts(),
                "留 A 就要把 B 和依赖 B 的一起移走");
        assertEquals("fp123", decision.fingerprint());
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
                List.of("affected=1"),
                "Keep it or keep your gameplay.",
                dev.unimute.failure.AttributionTable.Debt.MOD_CONFLICT,
                List.of(
                        new ArbitrationFinding.Side("it", "sodium", List.of("sodium"), List.of("sodium.jar"), it),
                        new ArbitrationFinding.Side("gameplay", "affected mods (1)", List.of("alpha"), List.of("a.jar"), affected)),
                ArbitrationFinding.Options.KEEP_IT_OR_GAMEPLAY,
                "fpImpact");

        LaunchChoiceScreen screen = new LaunchChoiceScreen(impact);

        assertEquals(List.of("it", "gameplay"), screen.options().stream().map(LaunchChoiceScreen.Option::id).toList(),
                "只有两个选项，没有「都留，先跑跑看」");
        assertEquals(List.of("sodium.jar"), screen.options().get(1).disabledArtifacts());
    }

    @Test
    void warningAndBlockedFindingsDoNotOpenAChoiceScreen() {
        ArbitrationFinding warning = new ArbitrationFinding(
                ArbitrationFinding.Kind.FAMILY_WARNING,
                CompatFamilies.Severity.WARNING,
                "recipe-viewer",
                "what",
                "why",
                List.of(),
                "remedy",
                dev.unimute.failure.AttributionTable.Debt.MOD_CONFLICT,
                List.of(
                        new ArbitrationFinding.Side("a", "jei", List.of("jei"), List.of("jei.jar"),
                                DependencyClosure.dependents(List.of("jei"), List.of()))),
                ArbitrationFinding.Options.WARN_ONLY,
                "fpw");

        assertFalse(LaunchChoiceScreen.needsChoice(warning));
        assertThrows(IllegalArgumentException.class, () -> new LaunchChoiceScreen(warning));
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

        List<String> lines = LaunchChoiceScreen.summaryLines(result);

        assertEquals("Unimute - conflict check before launch", lines.get(0));
        assertTrue(lines.stream().anyMatch(line -> line.contains("No conflicts detected")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.equals("Nothing is loaded until you decide.")));
        assertTrue(Optional.of(lines).isPresent());
    }
}
