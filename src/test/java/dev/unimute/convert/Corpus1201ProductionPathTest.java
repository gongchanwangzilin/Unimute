package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGap;
import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 45 件 1.20.1 真实语料在<b>转换层</b>的正向证据：每一件都能被判定格式、被转换，且缺口为零。
 *
 * <p>这条补的是方向二——「该放的真的放了」。`RealArtifactTest` 那 8 件是 1.21.1 制品（`round4/mods`），
 * 它们该验的是版本闸拒得对；「1.20.1 件能走通」此前<b>没有任何正向证据</b>。
 *
 * <p>三条口径都写死在这里：
 *
 * <ol>
 *   <li><b>语料按台账指</b>：件清单从 {@code ledger.tsv} 的 {@code local_path} 列读，不写死目录——
 *       同名不同件的分歧（`cloth-config-11.1.136-forge` 与 `cloth-config-15.0.140-neoforge`）就是
 *       「按目录指语料」造出来的；</li>
 *   <li><b>两个方向都断言</b>：不只是「转换成功」，还要<b>缺口为零</b>——一个带三条缺口的件也会转换成功，
 *       只断前者等于把债算成通过；失败时逐件打印缺口码；</li>
 *   <li><b>件数写死</b>：语料被挪走一半也要立刻红，不许「空输入得到合法结论」。</li>
 * </ol>
 *
 * <p>格式判定与转换都走产品那条路（{@link LoaderClaims#select} + 对应转换器），不另写一份分派。
 * 台账路径可用 {@code -Dunimute.corpus.ledger=…} 覆盖，默认取工作副本上的那一份。
 */
class Corpus1201ProductionPathTest {

    /** 台账里的件数，改动它就是语料变了——必须显式改这个常量，不许静默跟随。 */
    private static final int EXPECTED_ARTIFACTS = 45;

    private static final Path LEDGER = Path.of(
            System.getProperty(
                    "unimute.corpus.ledger",
                    System.getProperty("user.home") + "/.capy/work/corpus1201/ledger.tsv"));

    @Test
    void everyCorpus1201ArtifactConvertsWithZeroGaps() throws IOException {
        assertTrue(
                Files.isRegularFile(LEDGER),
                "台账必须存在，口径是「台账路径 + 件数 + 行号」：实际缺 " + LEDGER);
        List<Row> rows = readLedger(LEDGER);
        assertEquals(EXPECTED_ARTIFACTS, rows.size(), "台账件数变了就是语料变了，必须立刻红：" + LEDGER);

        List<String> problems = new ArrayList<>();
        for (Row row : rows) {
            Path artifact = Path.of(row.localPath());
            if (!Files.isRegularFile(artifact)) {
                problems.add(row.fileName() + "：台账指到的件不在本地（" + artifact + "）");
                continue;
            }
            convertOne(row.fileName(), artifact, problems);
        }
        assertTrue(
                problems.isEmpty(),
                () -> "1.20.1 语料里每一件都必须转换成功且缺口为零，实际有问题：\n" + String.join("\n", problems));
    }

    private static void convertOne(String name, Path artifact, List<String> problems) throws IOException {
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
        switch (chosen.format()) {
            case FABRIC -> {
                FabricConverter.Outcome outcome = new FabricConverter().convert(artifact);
                if (outcome instanceof FabricConverter.Outcome.Converted converted) {
                    recordGaps(name, converted.gaps(), problems);
                } else {
                    problems.add(name + "：Fabric 转换未成功（" + outcome + "）");
                }
            }
            case NEOFORGE -> {
                NeoForgeConverter.Outcome outcome = new NeoForgeConverter().convert(artifact);
                if (outcome instanceof NeoForgeConverter.Outcome.Converted converted) {
                    recordGaps(name, converted.gaps(), problems);
                } else {
                    problems.add(name + "：NeoForge 转换未成功（" + outcome + "）");
                }
            }
            case FORGE -> {
                dev.unimute.convert.forge.ForgeConverter.Outcome outcome =
                        new dev.unimute.convert.forge.ForgeConverter().convert(artifact);
                if (outcome instanceof dev.unimute.convert.forge.ForgeConverter.Outcome.Converted converted) {
                    recordGaps(name, converted.gaps(), problems);
                } else {
                    problems.add(name + "：Forge 转换未成功（" + outcome + "）");
                }
            }
        }
    }

    private static void recordGaps(String name, List<CapabilityGap> gaps, List<String> problems) {
        for (CapabilityGap gap : gaps) {
            problems.add(name + "：缺口 " + gap.code() + " ← " + gap.declaration() + "（" + gap.reason() + "）");
        }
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
}
