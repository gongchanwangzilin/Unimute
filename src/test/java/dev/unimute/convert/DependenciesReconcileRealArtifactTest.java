package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * 依赖段对账的<b>正面证据</b>：拿一件真实制品，把「原文块数 / 承载 / 缺口 / 差」原样打出来。
 *
 * <p>来由：此前「真实语料上等式成立」的根据是「全量测试里的真实制品用例没有抛」——那是间接证据：
 * 用例没抛也可能只是没走到这一段。这条用例直接在一件真实的 1.20.1 制品上跑产品转换路径
 * （{@code LoaderClaims.select} 定格式 → 对应转换器 → {@code GapLedger} 逐段对账），把这一行作为
 * **动态测试的显示名**交给 JUnit：
 *
 * <pre>
 * dependencies 制品=&lt;名&gt; 段=dependencies 原文块数=N 承载=M 缺口=K 留痕=0 差=N-M-K
 * </pre>
 *
 * <p>为什么用动态测试而不是 {@code System.out.println}：{@code build.gradle} 的 {@code testLogging}
 * 只订阅 {@code passed/failed/skipped} 事件、不开 {@code showStandardStreams}，打印出来的行不会进 CI 日志；
 * 而动态测试的名字出现在 {@code PASSED} 那一行里——**成功与失败都能在日志里读到同一行数字**。
 *
 * <p>制品的来源按顺序取：语料台账（CI 上 {@code .github/actions/mc-inputs} 落盘的
 * {@code ~/.capy/work/corpus1201/ledger.tsv}）→ 本机保留的真实制品目录 {@code ~/.capy/work/refm-jars}。
 * 两处都没有时 skip（缺的是输入，不是行为），与既有语料用例同一口径。
 *
 * <p>挑件规则：**第一件转换成功、且依赖段原文块数 &gt; 0 的制品**。依赖段为空的件证明不了这一段，
 * 遇到就跳过并记下名字——所以这条用例不会在空依赖的件上空转还算通过。
 */
class DependenciesReconcileRealArtifactTest {

    private static final Path LEDGER = Path.of(
            System.getProperty(
                    "unimute.corpus.ledger",
                    System.getProperty("user.home") + "/.capy/work/corpus1201/ledger.tsv"));

    /** 本机保留的真实制品（refmatrix 那一批）：台账不在时用它，CI 上也一样能跑到。 */
    private static final Path LOCAL_JARS =
            Path.of(System.getProperty("user.home") + "/.capy/work/refm-jars");

    private static final String SEGMENT = "dependencies";

    @TestFactory
    Stream<DynamicTest> dependenciesSegmentReconcilesOnARealArtifact() throws Exception {
        List<Path> candidates = candidates();
        assumeTrue(
                !candidates.isEmpty(),
                () -> "corpus-absent ledger=" + LEDGER.toAbsolutePath() + " localJars=" + LOCAL_JARS.toAbsolutePath()
                        + "：真实制品一处都没到，这条用例本轮没跑（记 skipped，不记通过）");

        List<String> skipped = new ArrayList<>();
        for (Path artifact : candidates) {
            Converted converted;
            try {
                converted = convert(artifact);
            } catch (RuntimeException error) {
                // 转换期整件拒绝（缺描述符、版本不符…）：不是这一段要证明的东西，换下一件。
                skipped.add(artifact.getFileName() + "：转换期拒绝 " + error.getClass().getSimpleName());
                continue;
            }
            if (converted == null) {
                skipped.add(artifact.getFileName() + "：形态不是「已转换」");
                continue;
            }
            SegmentCounts counts = converted.biggestDependenciesSegment();
            if (counts.declared() == 0) {
                skipped.add(artifact.getFileName() + "：依赖段原文块数为 0（这段证明不了）");
                continue;
            }
            String line = "制品=" + artifact.getFileName()
                    + " 段=" + SEGMENT
                    + " 原文块数=" + counts.declared()
                    + " 承载=" + counts.carried()
                    + " 缺口=" + counts.gaps()
                    + " 留痕=" + counts.ignored()
                    + " 差=" + (counts.declared() - counts.carried() - counts.gaps() - counts.ignored());
            int accounted = counts.carried() + counts.gaps() + counts.ignored();
            return Stream.of(dynamicTest(
                    line,
                    () -> assertEquals(
                            counts.declared(),
                            accounted,
                            () -> "依赖段不平（" + line + "）；本次跳过未承载的制品：" + skipped)));
        }
        throw new AssertionError("语料里没有一件「转换成功且依赖段非空」的真实制品；逐件原因：" + skipped);
    }

    /** 一个制品在某一段上的四个数。 */
    private record SegmentCounts(int declared, int carried, int gaps, int ignored) {}

    /** 转换结果里这一段的四数：取依赖段原文块数最大的那份 IR（多模组制品逐份 IR 各有一份分母）。 */
    private record Converted(List<SegmentCounts> segments) {

        SegmentCounts biggestDependenciesSegment() {
            return segments.stream()
                    .max(Comparator.comparingInt(SegmentCounts::declared))
                    .orElse(new SegmentCounts(0, 0, 0, 0));
        }
    }

    /** 走产品的路：制品 → 格式判定（{@link LoaderClaims#select}）→ 对应转换器 → 对账。 */
    private static Converted convert(Path artifact) throws IOException {
        SourceJar jar;
        switch (SourceJar.read(artifact)) {
            case SourceJar.Outcome.Opened opened -> jar = opened.jar();
            case SourceJar.Outcome.Refused refused -> {
                return null;
            }
        }
        LoaderClaims.Selection selection = LoaderClaims.select(jar);
        if (!(selection instanceof LoaderClaims.Chosen chosen)) {
            return null;
        }
        return switch (chosen.format()) {
            case FABRIC -> {
                FabricConverter.Outcome outcome = new FabricConverter().convert(artifact);
                yield outcome instanceof FabricConverter.Outcome.Converted converted
                        ? new Converted(List.of(counts(converted.ir(), converted.surface())))
                        : null;
            }
            case NEOFORGE -> {
                NeoForgeConverter.Outcome outcome = new NeoForgeConverter().convert(artifact);
                yield outcome instanceof NeoForgeConverter.Outcome.Converted converted
                        ? new Converted(List.of(counts(converted.ir(), converted.surface())))
                        : null;
            }
            default -> {
                dev.unimute.convert.forge.ForgeConverter.Outcome outcome =
                        new dev.unimute.convert.forge.ForgeConverter().convert(artifact);
                if (outcome instanceof dev.unimute.convert.forge.ForgeConverter.Outcome.Converted converted) {
                    List<SegmentCounts> segments = new ArrayList<>();
                    for (UmIr.Mod ir : converted.irs()) {
                        segments.add(counts(ir, converted.surfaceFor(ir)));
                    }
                    yield new Converted(List.copyOf(segments));
                }
                yield null;
            }
        };
    }

    private static SegmentCounts counts(UmIr.Mod ir, GapLedger.DeclarationSurface surface) {
        return new SegmentCounts(
                surface.declared().getOrDefault(GapLedger.Segment.DEPENDENCIES, 0),
                ir.dependencies().size(),
                surface.gaps().getOrDefault(GapLedger.Segment.DEPENDENCIES, 0),
                surface.ignored().getOrDefault(GapLedger.Segment.DEPENDENCIES, 0));
    }

    /** 候选制品：先台账，再本机保留目录；同一路径只出现一次，顺序固定。 */
    private static List<Path> candidates() throws IOException {
        List<Path> candidates = new ArrayList<>();
        if (Files.isRegularFile(LEDGER)) {
            for (String line : Files.readAllLines(LEDGER)) {
                for (String column : line.split("\t")) {
                    if (column.endsWith(".jar") && Files.isRegularFile(Path.of(column))) {
                        candidates.add(Path.of(column));
                        break;
                    }
                }
            }
        }
        if (Files.isDirectory(LOCAL_JARS)) {
            try (Stream<Path> walk = Files.walk(LOCAL_JARS, 2)) {
                walk.filter(path -> path.getFileName().toString().endsWith(".jar"))
                        .filter(Files::isRegularFile)
                        .sorted()
                        .forEach(candidates::add);
            }
        }
        return candidates.stream().distinct().toList();
    }
}
