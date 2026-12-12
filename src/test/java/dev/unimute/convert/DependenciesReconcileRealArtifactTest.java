package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.abort;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * 依赖段对账的<b>正面证据</b>：<b>三种描述符各一件真实制品</b>，把「原文块数 / 承载 / 缺口 / 差」原样打出来。
 *
 * <p>来由：此前「真实语料上等式成立」的根据是「全量测试里的真实制品用例没有抛」——那是间接证据：
 * 用例没抛也可能只是没走到这一段。这条用例分别在 Fabric（{@code fabric.mod.json}）、
 * Forge（{@code META-INF/mods.toml}）、NeoForge（{@code META-INF/neoforge.mods.toml}）各挑一件真实制品，
 * 跑产品转换路径（{@code LoaderClaims.select} 定格式 → 对应转换器 → {@code GapLedger} 逐段对账），
 * 把这一行作为**动态测试的显示名**交给 JUnit：
 *
 * <pre>
 * 格式=&lt;fabric|forge|neoforge&gt; 描述符=&lt;实际读的那份描述符&gt; 制品=&lt;名&gt; 段=dependencies 原文块数=N 承载=M 缺口=K 留痕=0 差=N-M-K
 * </pre>
 *
 * <p>为什么用动态测试而不是 {@code System.out.println}：{@code build.gradle} 的 {@code testLogging}
 * 只订阅 {@code passed/failed/skipped} 事件、不开 {@code showStandardStreams}，打印出来的行不会进 CI 日志；
 * 动态测试的名字出现在 {@code PASSED}/{@code SKIPPED} 那一行里——**成功、失败、凑不齐三种结局都能在日志里读到**。
 *
 * <p><b>Forge 与 NeoForge 的端点边界</b>：1.20.1 的这两家共用描述符体系，同一个 jar 可能同时带
 * {@code mods.toml} 与 {@code neoforge.mods.toml}。哪一份算这一类由**产品自己的格式判定**
 * （{@link LoaderClaims#select}）决定，行里把 {@code 描述符=} 原样写出来——读的是哪份、为什么算这一类，
 * 都落在那一格上，不用读的人再猜。
 *
 * <p>输入来源按顺序取：语料台账（CI 上 {@code .github/actions/mc-inputs} 落盘的
 * {@code ~/.capy/work/corpus1201/ledger.tsv}）→ 本机保留的真实制品目录 {@code ~/.capy/work/refm-jars}。
 * 两处都没有时 skip 并打 {@code corpus-absent}（缺的是输入，不是行为）。
 *
 * <p>挑件规则（每种格式各按它挑）：**第一件该格式、转换成功、且依赖段原文块数 &gt; 0 的制品**。
 * 依赖段为空的件证明不了这一段，跳过并记名；某种格式一件都挑不到时，那一条显示名里写明凑不齐的原因，
 * 本条按 aborted（记 SKIPPED、不记通过）——**不许用一件 Fabric 代表三种**。
 */
class DependenciesReconcileRealArtifactTest {

    private static final Path LEDGER = Path.of(
            System.getProperty(
                    "unimute.corpus.ledger",
                    System.getProperty("user.home") + "/.capy/work/corpus1201/ledger.tsv"));

    /** 本机保留的真实制品（refmatrix 那一批）：台账不在时用它，CI 上也一样能跑到。 */
    private static final Path LOCAL_JARS =
            Path.of(System.getProperty("user.home") + "/.capy/work/refm-jars");

    /** 每种格式优先取的那件：名字固定，结果才可复现（挑件顺序不靠目录遍历的巧合）。 */
    private static final Map<String, String> PREFERRED = Map.of(
            "fabric", "appleskin-fabric-mc1.20.1-2.5.2.jar",
            "forge", "create-1.20.1-6.0.8.jar");

    /** NeoForge 的描述符：凑不齐时要点名「语料里哪几件带它、它们的依赖段各是几条」。 */
    private static final String NEOFORGE_DESCRIPTOR = "META-INF/neoforge.mods.toml";

    @TestFactory
    Stream<DynamicTest> dependenciesSegmentReconcilesOnRealArtifacts() throws Exception {
        List<Path> candidates = candidates();
        assumeTrue(
                !candidates.isEmpty(),
                () -> "corpus-absent ledger=" + LEDGER.toAbsolutePath() + " localJars=" + LOCAL_JARS.toAbsolutePath()
                        + "：真实制品一处都没到，这条用例本轮没跑（记 skipped，不记通过）");

        Map<LoaderClaims.Format, Evidence> found = new EnumMap<>(LoaderClaims.Format.class);
        // 每种格式「转换成功」的件数：凑不齐时用来说明是「语料里没有这种格式」还是「有但依赖段是空的」。
        Map<LoaderClaims.Format, Integer> seen = new EnumMap<>(LoaderClaims.Format.class);
        List<String> skipped = new ArrayList<>();
        // 带 neoforge.mods.toml 的制品逐个点名：凑不齐时要说清「语料里哪几件带它、依赖段各几条」，
        // 而不是只留一句「没有 NeoForge 制品」。
        List<String> neoForgeDescriptorJars = new ArrayList<>();
        for (Path artifact : candidates) {
            if (found.size() == LoaderClaims.Format.values().length) {
                break;
            }
            SourceJar jar;
            switch (SourceJar.read(artifact)) {
                case SourceJar.Outcome.Opened opened -> jar = opened.jar();
                case SourceJar.Outcome.Refused refused -> {
                    skipped.add(artifact.getFileName() + "：制品打不开");
                    continue;
                }
            }
            boolean carriesNeoForgeDescriptor = jar.has(NEOFORGE_DESCRIPTOR);
            Conversion conversion;
            try {
                conversion = convert(jar, artifact);
            } catch (RuntimeException error) {
                // 转换期整件拒绝（缺描述符、版本不符…）：不是这一段要证明的东西，换下一件。
                skipped.add(artifact.getFileName() + "：转换期拒绝 " + error.getClass().getSimpleName());
                if (carriesNeoForgeDescriptor) {
                    neoForgeDescriptorJars.add(artifact.getFileName() + "（转换期拒绝，依赖段数不出来）");
                }
                continue;
            }
            if (conversion == null) {
                skipped.add(artifact.getFileName() + "：形态不是「已转换」");
                if (carriesNeoForgeDescriptor) {
                    neoForgeDescriptorJars.add(artifact.getFileName() + "（形态不是「已转换」）");
                }
                continue;
            }
            seen.merge(conversion.format(), 1, Integer::sum);
            SegmentCounts counts = conversion.converted().biggestDependenciesSegment();
            if (carriesNeoForgeDescriptor) {
                neoForgeDescriptorJars.add(artifact.getFileName() + "（产品判定格式=" + conversion.format().label()
                        + "，依赖段原文块数=" + counts.declared() + "）");
            }
            if (found.containsKey(conversion.format())) {
                continue;
            }
            if (counts.declared() == 0) {
                skipped.add(artifact.getFileName() + "（" + conversion.format().label() + "）：依赖段原文块数为 0");
                continue;
            }
            found.put(conversion.format(), new Evidence(artifact, conversion.descriptor(), counts));
        }

        List<DynamicTest> tests = new ArrayList<>();
        for (LoaderClaims.Format format : LoaderClaims.Format.values()) {
            Evidence evidence = found.get(format);
            if (evidence == null) {
                String reason = "格式=" + format.label()
                        + " 凑不齐：语料内无「带依赖段（原文块数 > 0）的 " + format.label() + " 制品」；"
                        + "带 " + NEOFORGE_DESCRIPTOR + " 的制品逐个点名：" + neoForgeDescriptorJars
                        + "；候选里转换成功的件数按格式 " + describe(seen)
                        + "（逐件跳过原因：" + skipped + "）；"
                        + "端点边界：1.20.1 的 NeoForge 与 Forge 共用 mods.toml 描述符体系"
                        + "（见 LoaderClaims.Format#inFamily 的说明），所以带 neoforge.mods.toml 的制品"
                        + "也可能被产品判定成 forge 或 fabric——上面点名的每一件都写了它被判定成哪一种、依赖段几条";
                tests.add(dynamicTest(reason, () -> abort(reason)));
                continue;
            }
            SegmentCounts counts = evidence.counts();
            String line = "格式=" + format.label()
                    + " 描述符=" + evidence.descriptor()
                    + " 制品=" + evidence.artifact().getFileName()
                    + " 段=dependencies"
                    + " 原文块数=" + counts.declared()
                    + " 承载=" + counts.carried()
                    + " 缺口=" + counts.gaps()
                    + " 留痕=" + counts.ignored()
                    + " 差=" + (counts.declared() - counts.carried() - counts.gaps() - counts.ignored());
            int accounted = counts.carried() + counts.gaps() + counts.ignored();
            tests.add(dynamicTest(
                    line,
                    () -> assertEquals(
                            counts.declared(),
                            accounted,
                            () -> "依赖段不平（" + line + "）；本次跳过未承载的制品：" + skipped)));
        }
        return tests.stream();
    }

    /** 「fabric=12、forge=30、neoforge=0」这种形状：凑不齐时用来分清「没有这种格式」与「有但依赖段空」。 */
    private static String describe(Map<LoaderClaims.Format, Integer> seen) {
        List<String> parts = new ArrayList<>();
        for (LoaderClaims.Format format : LoaderClaims.Format.values()) {
            parts.add(format.label() + "=" + seen.getOrDefault(format, 0));
        }
        return String.join("、", parts);
    }

    /** 一件制品在某一段上的四个数。 */
    private record SegmentCounts(int declared, int carried, int gaps, int ignored) {}

    /** 一种格式挑中的那件制品：制品、实际读的描述符、四数。 */
    private record Evidence(Path artifact, String descriptor, SegmentCounts counts) {}

    /** 一次转换：产品判定的格式、实际读的描述符、以及逐份 IR 的四数。 */
    private record Conversion(LoaderClaims.Format format, String descriptor, Converted converted) {}

    /** 转换结果里这一段的四数：取依赖段原文块数最大的那份 IR（多模组制品逐份 IR 各有一份分母）。 */
    private record Converted(List<SegmentCounts> segments) {

        SegmentCounts biggestDependenciesSegment() {
            return segments.stream()
                    .max(Comparator.comparingInt(SegmentCounts::declared))
                    .orElse(new SegmentCounts(0, 0, 0, 0));
        }
    }

    /** 走产品的路：制品 → 格式判定（{@link LoaderClaims#select}）→ 对应转换器 → 对账。 */
    private static Conversion convert(SourceJar jar, Path artifact) throws IOException {
        LoaderClaims.Selection selection = LoaderClaims.select(jar);
        if (!(selection instanceof LoaderClaims.Chosen chosen)) {
            return null;
        }
        String descriptor = chosen.claims().isEmpty() ? "?" : chosen.claims().get(0).descriptor();
        Converted converted = switch (chosen.format()) {
            case FABRIC -> {
                FabricConverter.Outcome outcome = new FabricConverter().convert(artifact);
                yield outcome instanceof FabricConverter.Outcome.Converted c
                        ? new Converted(List.of(counts(c.ir(), c.surface())))
                        : null;
            }
            case NEOFORGE -> {
                NeoForgeConverter.Outcome outcome = new NeoForgeConverter().convert(artifact);
                yield outcome instanceof NeoForgeConverter.Outcome.Converted c
                        ? new Converted(List.of(counts(c.ir(), c.surface())))
                        : null;
            }
            default -> {
                dev.unimute.convert.forge.ForgeConverter.Outcome outcome =
                        new dev.unimute.convert.forge.ForgeConverter().convert(artifact);
                if (outcome instanceof dev.unimute.convert.forge.ForgeConverter.Outcome.Converted c) {
                    List<SegmentCounts> segments = new ArrayList<>();
                    for (UmIr.Mod ir : c.irs()) {
                        segments.add(counts(ir, c.surfaceFor(ir)));
                    }
                    yield new Converted(List.copyOf(segments));
                }
                yield null;
            }
        };
        return converted == null ? null : new Conversion(chosen.format(), descriptor, converted);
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
        // 优先件排在最前：结果可复现，挑件顺序不靠目录遍历的巧合。
        List<Path> preferred = new ArrayList<>();
        List<Path> rest = new ArrayList<>();
        for (Path candidate : candidates.stream().distinct().toList()) {
            if (PREFERRED.containsValue(candidate.getFileName().toString())) {
                preferred.add(candidate);
            } else {
                rest.add(candidate);
            }
        }
        preferred.sort(Comparator.comparingInt(path -> rank(path.getFileName().toString())));
        preferred.addAll(rest);
        return List.copyOf(preferred);
    }

    /** 优先件之间的固定顺序：fabric 先、forge 后（与 {@link #PREFERRED} 的键顺序一致）。 */
    private static int rank(String fileName) {
        if (fileName.equals(PREFERRED.get("fabric"))) {
            return 0;
        }
        return fileName.equals(PREFERRED.get("forge")) ? 1 : 2;
    }
}
