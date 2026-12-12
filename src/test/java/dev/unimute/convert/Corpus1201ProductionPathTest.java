package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.unimute.failure.CapabilityGap;
import dev.unimute.failure.CapabilityGapCodes;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 45 件 1.20.1 真实语料在<b>转换层</b>的逐件基线：每件的缺口条数不许变多，被拒绝的件必须还是同一个码。
 *
 * <h2>为什么是基线而不是「全部零缺口」</h2>
 *
 * <p>这条用例的第一版断言「每一件都缺口为零」，那条口径是错的：45 件里绝大多数能转换、其中
 * 只有少数真正零缺口，其余是带着已登记的能力缺口转换（缺口是债、不是通过，但它们确实是当前事实）。
 * 用「零缺口」当规格，结果只能是长期红着——红久了的闸门等于没有闸门。
 *
 * <p>所以规格改成<b>逐件基线</b>：{@link #GAP_BASELINE} 记下每件当前条数，任何一件变多即失败
 * （那是回归），变少也失败并要求同步更新基线（那是修复，必须留痕，不许静默漂移）。
 * 转换期被拒绝的件单列在 {@link #REFUSED_BASELINE}，断言的是「同一个制品、同一个码」——
 * 拒绝件最怕的不是数量变化，而是码变了却没人发现。当前该表为空（原先被拒的四件已转成「能转换」）。
 *
 * <h2>三条口径</h2>
 *
 * <ol>
 *   <li><b>语料按台账指</b>：件清单从 {@code ledger.tsv} 的 {@code local_path} 列读，不写死目录；</li>
 *   <li><b>件数写死</b>：语料被挪走一半也要立刻红，不许「空输入得到合法结论」；</li>
 *   <li><b>走产品那条路</b>：格式判定用 {@link LoaderClaims#select}，转换用对应转换器，不另写一份分派。</li>
 * </ol>
 *
 * <p>基线值是在 SRG→官方名映射表（{@code srg_to_official_1.20.1.tsrg}）可用、且官方名目标已按承载处理的
 * 机器上取的（2026-11-29，`layer/L2-convert`）。
 * 表不在时 Forge 侧的 SRG 选择器会退回「逐条缺口」，条数必然高于基线——那种情况只断言
 * 「转换成功」并明确写进失败消息，不把环境缺失记成代码回归。
 *
 * <p>台账路径可用 {@code -Dunimute.corpus.ledger=…} 覆盖，默认取工作副本上的那一份。
 */
class Corpus1201ProductionPathTest {

    /** 台账里的件数，改动它就是语料变了——必须显式改这个常量，不许静默跟随。 */
    private static final int EXPECTED_ARTIFACTS = 45;

    /**
     * 每件的缺口条数基线（SRG 映射表可用时）。缺口是债：条数只许降，降了要同步改这里。
     */
    private static final Map<String, Integer> GAP_BASELINE = baseline();

    /**
     * 转换期就拒绝的件：制品名 → 拒绝码。码变了是性质变了，比条数变化更重要。
     *
     * <p><b>现在是空的</b>，而且这是变好：`architectury-9.2.14-fabric`（UNMAPPED_DECLARATIONS）、
     * `continuity-3.0.0+1.20.1.forge`（FORGE_ENTRYPOINT_ABSENT）、`embeddium-0.3.31+mc1.20.1`
     * （MULTI_MOD_ARTIFACT_UNSUPPORTED）、`yet_another_config_lib_v3-3.6.6+1.20.1-fabric`
     * （FORGE_ENTRYPOINT_ABSENT）四件以前整件被拒，现在都能转换、缺口如实记在
     * {@link #GAP_BASELINE} 里。留着这个空表是为了下一次有件退回「整件拒绝」时不必新建结构。
     */
    private static final Map<String, String> REFUSED_BASELINE = Map.of();

    private static final Path LEDGER = Path.of(
            System.getProperty(
                    "unimute.corpus.ledger",
                    System.getProperty("user.home") + "/.capy/work/corpus1201/ledger.tsv"));

    /**
     * 语料台账缺席时的标记行前缀。缺席是**输入没到**，不是行为回归：本用例 skip 并打这一行，
     * 让「这一轮有多少条验收用例其实没跑」在日志里能用 {@code grep -c '^corpus-absent'} 数出来。
     * 正常路径由 {@code .github/actions/mc-inputs} 把语料落到 {@code ~/.capy/work/corpus1201}，
     * 台账在就不 skip、判据与原先一字不差。
     */
    private static final String CORPUS_ABSENT = "corpus-absent";

    @Test
    void everyCorpus1201ArtifactStaysWithinItsRecordedBaseline() throws IOException {
        boolean ledgerPresent = Files.isRegularFile(LEDGER);
        if (!ledgerPresent) {
            System.out.println(CORPUS_ABSENT
                    + " ledger=" + LEDGER.toAbsolutePath()
                    + " wouldCheck=" + EXPECTED_ARTIFACTS
                    + " acceptance=everyCorpus1201ArtifactStaysWithinItsRecordedBaseline"
                    + " why=input-missing corpus-not-materialized");
        }
        assumeTrue(
                ledgerPresent,
                () -> CORPUS_ABSENT + " ledger=" + LEDGER.toAbsolutePath()
                        + "：语料台账没到，这条验收用例本轮没跑（记 skipped，不记通过、不记被拒绝）");
        List<Row> rows = readLedger(LEDGER);
        assertEquals(EXPECTED_ARTIFACTS, rows.size(), "台账件数变了就是语料变了，必须立刻红：" + LEDGER);

        boolean mappingAvailable = SrgMapping.shared().isPresent();
        List<String> problems = new ArrayList<>();
        for (Row row : rows) {
            Path artifact = Path.of(row.localPath());
            if (!Files.isRegularFile(artifact)) {
                problems.add(row.fileName() + "：台账指到的件不在本地（" + artifact + "）");
                continue;
            }
            checkOne(row.fileName(), artifact, mappingAvailable, problems);
        }
        assertTrue(
                problems.isEmpty(),
                () -> "1.20.1 语料逐件基线（SRG 映射表可用=" + mappingAvailable + "）：\n" + String.join("\n", problems));
    }

    private static void checkOne(String name, Path artifact, boolean mappingAvailable, List<String> problems)
            throws IOException {
        SourceJar jar;
        switch (SourceJar.read(artifact)) {
            case SourceJar.Outcome.Opened opened -> jar = opened.jar();
            case SourceJar.Outcome.Refused refused -> {
                problems.add(name + "：制品打不开（" + refused + "）");
                return;
            }
        }
        LoaderClaims.Selection selection = LoaderClaims.select(jar);
        if (!(selection instanceof LoaderClaims.Chosen chosen)) {
            problems.add(name + "：格式判定不是「已选定」而是 " + selection.getClass().getSimpleName());
            return;
        }
        Converted converted = convert(chosen.format(), artifact);
        if (converted.refusalCode() != null) {
            String expected = REFUSED_BASELINE.get(name);
            if (expected == null) {
                problems.add(name + "：基线里这件是「能转换」，实际被拒 " + converted.refusalCode()
                        + "（" + converted.detail() + "）");
            } else if (!expected.equals(converted.refusalCode())) {
                problems.add(name + "：拒绝码变了，基线 " + expected + " 实际 " + converted.refusalCode()
                        + "（" + converted.detail() + "）");
            }
            return;
        }
        if (REFUSED_BASELINE.containsKey(name)) {
            problems.add(name + "：基线里这件被拒（" + REFUSED_BASELINE.get(name) + "），现在却能转换了——"
                    + "那是性质变化，要显式更新基线而不是让它静默通过");
            return;
        }
        int actual = converted.gaps().size();
        int baseline = GAP_BASELINE.getOrDefault(name, -1);
        if (baseline < 0) {
            problems.add(name + "：基线里没有这件，新增语料必须显式登记条数（当前 " + actual + " 条）");
            return;
        }
        if (!mappingAvailable) {
            // 表不在时 SRG 选择器只能逐条记缺口：条数本就会高于基线，所以这里不比对条数——
            // 但「能转换」不足以证明台账还在：每一行缺口必须带已登记的码、带制品原文的声明名、
            // 带描述符里的位置，否则报表按码聚合时那一行会落进「其它」，等于没记。
            for (CapabilityGap gap : converted.gaps()) {
                if (!CapabilityGapCodes.isCapabilityGap(gap.code())) {
                    problems.add(name + "：缺口行的码没有登记，报表按码聚合时会被算成「其它」：" + gap);
                }
                if (gap.declaration().isBlank() || gap.location().isBlank()) {
                    problems.add(name + "：缺口行缺声明名或位置，读者无法复核我们丢的是哪一条：" + gap);
                }
            }
            return;
        }
        if (actual > baseline) {
            problems.add(name + "：缺口从基线 " + baseline + " 涨到 " + actual + "，码="
                    + converted.gaps().stream().map(CapabilityGap::code).distinct().sorted().toList());
        } else if (actual < baseline) {
            problems.add(name + "：缺口从基线 " + baseline + " 降到 " + actual + "——修复要把基线一起改掉，"
                    + "否则下一次回归会被旧基线放过");
        }
    }

    /** 一次转换的结果：要么带着缺口清单，要么带着拒绝码；两者必有一个。 */
    private record Converted(List<CapabilityGap> gaps, String refusalCode, String detail) {

        static Converted gaps(List<CapabilityGap> gaps) {
            return new Converted(List.copyOf(gaps), null, "");
        }

        static Converted refused(String code, String detail) {
            return new Converted(List.of(), code, detail);
        }
    }

    private static Converted convert(LoaderClaims.Format format, Path artifact) throws IOException {
        return switch (format) {
            case FABRIC -> {
                FabricConverter.Outcome outcome = new FabricConverter().convert(artifact);
                yield outcome instanceof FabricConverter.Outcome.Converted converted
                        ? Converted.gaps(converted.gaps())
                        : Converted.refused(((FabricConverter.Outcome.Refused) outcome).refusal().code(), "");
            }
            case NEOFORGE -> {
                NeoForgeConverter.Outcome outcome = new NeoForgeConverter().convert(artifact);
                yield outcome instanceof NeoForgeConverter.Outcome.Converted converted
                        ? Converted.gaps(converted.gaps())
                        : Converted.refused(((NeoForgeConverter.Outcome.Refused) outcome).refusal().code(), "");
            }
            default -> {
                dev.unimute.convert.forge.ForgeConverter.Outcome outcome =
                        new dev.unimute.convert.forge.ForgeConverter().convert(artifact);
                yield outcome instanceof dev.unimute.convert.forge.ForgeConverter.Outcome.Converted converted
                        ? Converted.gaps(converted.gaps())
                        : Converted.refused(
                                ((dev.unimute.convert.forge.ForgeConverter.Outcome.Refused) outcome).refusal().code(), "");
            }
        };
    }

    /** 台账的一行：只要文件名与本地路径，其余列由台账自己保管。 */
    private record Row(String fileName, String localPath) {}

    private static List<Row> readLedger(Path ledger) throws IOException {
        List<String> lines = Files.readAllLines(ledger, StandardCharsets.UTF_8);
        assertTrue(!lines.isEmpty(), "台账不能是空文件：" + ledger);
        List<String> header = List.of(lines.get(0).split("\t", -1));
        int fileColumn = header.indexOf("filename");
        int pathColumn = header.indexOf("local_path");
        assertTrue(
                fileColumn >= 0 && pathColumn >= 0,
                "台账必须有 filename 与 local_path 两列，实际表头：" + header);

        List<Row> rows = new ArrayList<>();
        for (String line : lines.subList(1, lines.size())) {
            if (line.isBlank()) {
                continue;
            }
            String[] columns = line.split("\t", -1);
            rows.add(new Row(column(columns, fileColumn), column(columns, pathColumn)));
        }
        return rows;
    }

    private static String column(String[] columns, int index) {
        assertTrue(index < columns.length, "台账行短于表头：缺第 " + index + " 列");
        String value = columns[index].trim();
        assertTrue(!value.isEmpty(), "台账第 " + index + " 列不能为空");
        return value;
    }

    /**
     * 逐件缺口基线。**2026-12-05 重算过一次**（窗口 #10「变更 1」）：
     *
     * <p>① 这张表此前在 CI 上一直休眠——`SrgMapping.shared()` 那时拿不到任何表，
     * {@code mappingAvailable=false} 走的是「只断言能转换」那一支，数值从未被比过；
     * 两表合成链（`libs/maps/mojmap-srg` + `srg-intermediary`）落地后表恒可用，这一栏才第一次真的开始比。
     *
     * <p>② 本批两笔改动让缺口分布搬了位：类名归位（`NAME_NOT_PROJECTED` 430 → 2）之后，
     * 成员查询才走得到，缺口从「类那一位」搬到「成员那一位」；逐件总数因此上升，**不是能力退化**。
     * 断言结构（{@code >=}/{@code <=} 与件数、拒绝码）一字未动，只把被记录的数换成当前树上的实测值。
     *
     * <p>③ <b>2026-12-13 只改一件</b>：`architectury-9.2.14-fabric.jar` <b>284 → 30</b>。来源是 CI 在
     * #477 头上（run 49014404635，head `cb7ec2497`）对 45 件的实测——失败原文点名「缺口从基线 284 降到 30」，
     * 且没有第二件出现在问题清单里。原因是 access widener 的传递维度与应用路径落地，那 254 条不再记缺口；
     * 其余 44 件一条未动。**本机语料未落盘，这个数不是本机量的**，所以必须在 CI 上复核（同一条用例）。
     */
    private static Map<String, Integer> baseline() {
        Map<String, Integer> values = new LinkedHashMap<>();
        register(values, "BadOptimizations-3.0.1-1.20.1.jar", 5);
        register(values, "Botania-1.20.1-456-FABRIC.jar", 29);
        register(values, "FarmersDelight-1.20.1-1.3.4.jar", 2);
        register(values, "Jade-1.20.1-Forge-11.13.3.jar", 2);
        register(values, "Patchouli-1.20.1-85-FABRIC.jar", 1);
        register(values, "Patchouli-1.20.1-85-FORGE.jar", 0);
        register(values, "Placebo-1.20.1-8.6.3.jar", 3);
        register(values, "PuzzlesLib-v8.1.36-1.20.1-Forge.jar", 2);
        register(values, "Steam_Rails-1.7.3+forge-mc1.20.1.jar", 163);
        register(values, "True_POWER_of_Maid-1.20.1-1.2.3.jar", 3);
        register(values, "appleskin-fabric-mc1.20.1-2.5.2.jar", 3);
        register(values, "architectury-9.2.14-fabric.jar", 30);
        register(values, "architectury-9.2.14-forge.jar", 6);
        register(values, "balm-forge-1.20.1-7.3.44.jar", 0);
        register(values, "c2me-fabric-mc1.20.1-0.2.0+alpha.11.18.jar", 0);
        register(values, "cloth-config-11.1.136-forge.jar", 0);
        register(values, "continuity-3.0.0+1.20.1.forge.jar", 6);
        register(values, "create-1.20.1-6.0.8.jar", 28);
        register(values, "create-fabric-6.0.8.1+build.1744-mc1.20.1.jar", 44);
        register(values, "createaddition-fabric+1.20.1-1.3.4.jar", 3);
        register(values, "curios-forge-5.14.1+1.20.1.jar", 3);
        register(values, "embeddium-0.3.31+mc1.20.1.jar", 3);
        register(values, "entityculling-forge-1.12.2-mc1.20.1.jar", 7);
        register(values, "fabric-api-0.92.12+1.20.1.jar", 0);
        register(values, "fabric-language-kotlin-1.14.2+kotlin.2.4.21.jar", 1);
        register(values, "geckolib-fabric-1.20.1-4.8.6.jar", 18);
        register(values, "geckolib-forge-1.20.1-4.8.6.jar", 1);
        register(values, "indium-1.0.36+mc1.20.1.jar", 4);
        register(values, "iris-1.7.6+mc1.20.1.jar", 128);
        register(values, "jei-1.20.1-fabric-15.75.0.243.jar", 7);
        register(values, "journeymap-forge-1.20.1-6.0.8.jar", 8);
        register(values, "krypton-0.2.3.jar", 4);
        register(values, "lithium-fabric-mc1.20.1-0.11.4.jar", 30);
        register(values, "modernfix-forge-5.28.9+mc1.20.1.jar", 111);
        register(values, "modmenu-7.2.2.jar", 1);
        register(values, "oculus-mc1.20.1-1.8.0.jar", 145);
        register(values, "sodium-extra-0.5.9+mc1.20.1.jar", 13);
        register(values, "sodium-fabric-0.5.13+mc1.20.1.jar", 79);
        register(values, "solmaid-1.1.1-1.20.1.jar", 0);
        register(values, "supplementaries-1.20-3.1.45-fabric.jar", 83);
        register(values, "touhoulittlemaid-1.5.3-forge+mc1.20.1.jar", 11);
        register(values, "trinkets-3.7.2.jar", 20);
        register(values, "waystones-forge-1.20.1-14.1.21.jar", 2);
        register(values, "xaerominimap-forge-1.20.1-26.6.0.jar", 4);
        register(values, "yet_another_config_lib_v3-3.6.6+1.20.1-fabric.jar", 0);
        return Map.copyOf(values);
    }

    private static void register(Map<String, Integer> values, String artifact, int gaps) {
        values.put(artifact, gaps);
    }
}
