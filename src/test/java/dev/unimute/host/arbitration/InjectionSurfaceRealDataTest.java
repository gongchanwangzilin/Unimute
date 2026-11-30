package dev.unimute.host.arbitration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * 全局影响（{@code GLOBAL_IMPACT}）用 <b>L4 的真实注入面</b>跑一遍：schema 能不能读、视野缺口会不会被读成
 * 「它什么都不改」、以及「留它 / 留玩法」这一问在真实制品上到底该不该弹。
 *
 * <h2>数据</h2>
 *
 * <p>{@code handoffs/injection-surface-r13/}（L4 @ {@code fix/L4-semantics fde26852e}，38 件 1.20.1 语料，
 * 一件制品一个 {@code <jar>.json}）。目录不在就整条跳过——这些用例证明的是真实数据这条路，
 * 合成数据证明不了。
 *
 * <h2>为什么必须用真实数据</h2>
 *
 * <p>我自己第一版读的是 {@code rewrites[]}，而 L4 交的是 {@code entries[]}：键名不同，
 * 读出来是 0 条改写，{@code overlap} 自然是「零重叠」——那结论长得和「没有冲突」一模一样。
 * 这类假绿只有拿真文件跑才抓得到。
 */
class InjectionSurfaceRealDataTest {

    /** L4 的交付目录。测试机没有这份数据就跳过，不许用合成数据替身。 */
    private static Path handoffDir() {
        return Path.of(System.getProperty("user.home"), ".capy", "drive", "captain-523nq2",
                "handoffs", "injection-surface-r13");
    }

    private static ArbitrationArtifact artifact(String fileName, String modId, List<String> requires) {
        return new ArbitrationArtifact(
                fileName,
                DependencyClosureTest.sha(fileName),
                false,
                Optional.empty(),
                List.of(new ArbitrationArtifact.Member(modId, "1.0.0", requires, List.of())));
    }

    private static CompatFamilies.Rules rules(int threshold, List<CompatFamilies.Rule> families) {
        return new CompatFamilies.Rules(
                families, new CompatFamilies.GlobalImpact(threshold, CompatFamilies.Severity.CRITICAL), "fp0", List.of());
    }

    @Test
    void readsL4SchemaAndKeepsTheVisionGapVisible() {
        Path dir = handoffDir();
        assumeTrue(Files.isDirectory(dir), "没有 L4 的注入面交付，跳过：" + dir);

        List<String> notes = new ArrayList<>();
        Map<String, InjectionSurface.Surface> surfaces = InjectionSurface.load(dir, notes);

        assertEquals(38, surfaces.size(), "L4 交了 38 件，读出来是 " + surfaces.size() + " 件");
        InjectionSurface.Surface sodium = surfaces.get("sodium-fabric-0.5.13+mc1.20.1.jar");
        assertTrue(sodium != null && sodium.rewrites().size() > 100,
                "sodium 的改写面要真的读出来（README 报 137 个目标）");
        assertEquals(10, sodium.unresolved(), "unresolved 必须读进来：entries 少不等于它不动别处");
        assertTrue(notes.stream().anyMatch(note -> note.startsWith("injection-surface-vision-gap artifact="
                        + "sodium-fabric-0.5.13+mc1.20.1.jar")),
                "有没落成的声明就要留痕：" + notes);
        List<String> overlapNotes = new ArrayList<>(
                InjectionSurface.overlap(surfaces, InjectionSurface.Scope.none()).notes());
        assertTrue(overlapNotes.stream().anyMatch(note -> note.startsWith("overlap-vision-gap artifacts=")),
                "重叠数会偏小这件事必须在重叠计算里说出来：" + overlapNotes);
        assertTrue(notes.stream().noneMatch(note -> note.startsWith("injection-surface-unknown-kind")),
                "L4 的 kind 全在取值域内，出现 UNRECOGNIZED 说明我们的枚举与它对不上了：" + notes);
    }

    @Test
    void irisAndSodiumAreAnExpectedPairingNotBlastRadius() {
        Path dir = handoffDir();
        assumeTrue(Files.isDirectory(dir), "没有 L4 的注入面交付，跳过：" + dir);
        List<String> loadNotes = new ArrayList<>();
        Map<String, InjectionSurface.Surface> surfaces = InjectionSurface.load(dir, loadNotes);

        Map<String, InjectionSurface.Surface> pair = Map.of(
                "sodium-fabric-0.5.13+mc1.20.1.jar", surfaces.get("sodium-fabric-0.5.13+mc1.20.1.jar"),
                "iris-1.7.6+mc1.20.1.jar", surfaces.get("iris-1.7.6+mc1.20.1.jar"));
        Arbitrator.Result result = Arbitrator.evaluate(new Arbitrator.Case(
                List.of(
                        artifact("sodium-fabric-0.5.13+mc1.20.1.jar", "sodium", List.of()),
                        artifact("iris-1.7.6+mc1.20.1.jar", "iris", List.of("sodium"))),
                rules(2, List.of()),
                pair,
                InjectionSurface.Scope.none(),
                DomainLedger.Ledger.absent("test"),
                List.of()));

        assertTrue(result.findings().stream()
                        .noneMatch(finding -> finding.kind() == ArbitrationFinding.Kind.GLOBAL_IMPACT),
                "iris 按设计就往 sodium 里注入，共享 26 个目标不是弹片；判成「留它/留玩法」等于让玩家拆掉唯一正确的装法");
        assertTrue(result.observations().stream().anyMatch(line -> line.startsWith("global-impact-expected-pairing")
                        && line.contains("reason=dependency")),
                "剔掉这一对必须留一行理由：" + result.observations());
    }

    @Test
    void realRulesDoNotAskAPlayerToChooseOverIris() {
        Path dir = handoffDir();
        Path rulesJson = Path.of("rules", "compat-families.json");
        assumeTrue(Files.isDirectory(dir), "没有 L4 的注入面交付，跳过：" + dir);
        assumeTrue(Files.isRegularFile(rulesJson), "没有规则表，跳过：" + rulesJson);

        List<String> notes = new ArrayList<>();
        CompatFamilies.Rules realRules = CompatFamilies.load(rulesJson);
        Map<String, InjectionSurface.Surface> surfaces = InjectionSurface.load(dir, notes);

        Arbitrator.Result result = Arbitrator.evaluate(new Arbitrator.Case(
                List.of(
                        artifact("iris-1.7.6+mc1.20.1.jar", "iris", List.of("sodium")),
                        artifact("sodium-fabric-0.5.13+mc1.20.1.jar", "sodium", List.of()),
                        artifact("oculus-mc1.20.1-1.8.0.jar", "oculus", List.of()),
                        artifact("BadOptimizations-3.0.1-1.20.1.jar", "badoptimizations", List.of()),
                        artifact("jei-1.20.1-fabric-15.75.0.243.jar", "jei", List.of()),
                        artifact("supplementaries-1.20-3.1.45-fabric.jar", "supplementaries", List.of())),
                realRules,
                surfaces,
                InjectionSurface.Scope.none(),
                DomainLedger.Ledger.absent("test"),
                List.of()));

        assertTrue(result.observations().stream().anyMatch(line -> line.startsWith("global-impact artifact=iris")
                        && line.contains("blast=3")),
                "真实规则下 iris 的弹片是 3 件（sodium 走依赖、oculus 走同族），要把三个数一起印出来："
                        + result.observations());
        assertTrue(result.observations().stream().anyMatch(line -> line.contains("other=oculus")
                        && line.contains("reason=same-family:shader-loader")), result.observations().toString());
        assertTrue(result.findings().stream()
                        .noneMatch(finding -> finding.kind() == ArbitrationFinding.Kind.GLOBAL_IMPACT),
                "3 < 阈值 5：这一版真实语料上不该弹「留它 / 留玩法」，宁可只留观测行");
    }

    @Test
    void keepItOrGameplayMapsToTwoOptionsOnRealData() {
        Path dir = handoffDir();
        assumeTrue(Files.isDirectory(dir), "没有 L4 的注入面交付，跳过：" + dir);
        List<String> notes = new ArrayList<>();
        Map<String, InjectionSurface.Surface> surfaces = InjectionSurface.load(dir, notes);

        Arbitrator.Result result = Arbitrator.evaluate(new Arbitrator.Case(
                List.of(
                        artifact("iris-1.7.6+mc1.20.1.jar", "iris", List.of("sodium")),
                        artifact("sodium-fabric-0.5.13+mc1.20.1.jar", "sodium", List.of()),
                        artifact("oculus-mc1.20.1-1.8.0.jar", "oculus", List.of()),
                        artifact("BadOptimizations-3.0.1-1.20.1.jar", "badoptimizations", List.of()),
                        artifact("jei-1.20.1-fabric-15.75.0.243.jar", "jei", List.of()),
                        artifact("supplementaries-1.20-3.1.45-fabric.jar", "supplementaries", List.of())),
                rules(2, List.of()),
                surfaces,
                InjectionSurface.Scope.none(),
                DomainLedger.Ledger.absent("test"),
                List.of()));

        ArbitrationFinding impact = result.findings().stream()
                .filter(finding -> finding.kind() == ArbitrationFinding.Kind.GLOBAL_IMPACT)
                .filter(finding -> finding.subject().equals("iris-1.7.6+mc1.20.1.jar"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("阈值 2 下 iris 的 4 件弹片应当出「留它 / 留玩法」："
                        + result.observations()));
        assertEquals(ArbitrationFinding.Options.KEEP_IT_OR_GAMEPLAY, impact.options());

        LaunchChoiceModel model = new LaunchChoiceModel(impact);
        assertEquals(2, model.optionCount(), "只有两个选项，没有第三个");
        assertEquals(List.of("Keep iris"), List.of(model.options().get(0).label()),
                "第一项是「留它」，文案里是这一侧的名字");
        assertEquals(List.of("iris-1.7.6+mc1.20.1.jar"), model.options().get(1).disabledArtifacts(),
                "「留玩法」只移 iris 自己：" + model.options());
        List<String> blast = model.options().get(0).disabledArtifacts();
        assertTrue(blast.contains("BadOptimizations-3.0.1-1.20.1.jar"), "「留它」要移走被波及的那些：" + blast);
        assertTrue(blast.contains("jei-1.20.1-fabric-15.75.0.243.jar"), blast.toString());
        assertTrue(blast.contains("supplementaries-1.20-3.1.45-fabric.jar"), blast.toString());
        assertFalse(blast.contains("sodium-fabric-0.5.13+mc1.20.1.jar"),
                "sodium 是 iris 的依赖（同一对配着用），不许被这一问卷进来：" + blast);
    }
}
