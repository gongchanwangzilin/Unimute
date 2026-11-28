package dev.unimute.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * AGENTS.md 第 10 条的执行器（CLS-017）：统计表不得伪装成实测。
 *
 * <p>判定只认两个可机读的信号，避免"看起来标注了"就放行：
 *
 * <ol>
 *   <li>表头含 {@code CAPABILITY_GAP} 的表是统计表，其上方五行必须出现「非真实模组语料」，
 *       或同时出现 {@code SHA-256} 与 {@code 下载来源}（真实语料声明）；</li>
 *   <li>统计表的说明块里出现「拒绝率」或「实测」字样时，同样必须满足上一条的标注。</li>
 * </ol>
 *
 * <p>模板文件 {@code docs/delivery-template.md} 不参与扫描：它的正文必须引用这条规则本身。
 */
class DeliveryDocLabelTest {

    private static final Path DOCS = ClauseRegistry.resolveRepositoryRoot().resolve("docs");
    private static final String SIMULATED = "非真实模组语料";
    private static final String CAPTION_WINDOW = "拒绝率";
    private static final String OBSERVED_WORD = "实测";
    private static final List<String> REQUIRED_FOR_STATS = List.of("CAPABILITY_GAP");
    private static final int LOOKBACK = 5;

    @Test
    void everyDeliveryDocStatsTableDeclaresItsCorpus() throws IOException {
        List<String> problems = new ArrayList<>();
        for (Path doc : deliveryDocs(DOCS)) {
            problems.addAll(problemsOf(doc));
        }
        assertEquals(List.of(), problems, "统计表必须声明语料来源（真实语料写制品名/SHA-256/下载来源，否则写「非真实模组语料」）");
    }

    @Test
    void unlabelledStatsTableIsRejected(@TempDir Path directory) throws IOException {
        Path doc = directory.resolve("round9-delivery.md");
        Files.writeString(
                doc,
                """
                # 交付清单

                ## 四、统计表

                本轮对五种输入实测：

                | 输入 | CAPABILITY_GAP |
                | --- | --- |
                | 构造制品 | 1 |
                """,
                StandardCharsets.UTF_8);

        List<String> problems = problemsOf(doc);

        assertEquals(1, problems.size(), () -> "未标注语料的统计表必须被拒绝: " + problems);
        assertTrue(problems.get(0).contains(SIMULATED), problems.get(0));
    }

    @Test
    void labelledStatsTablePasses(@TempDir Path directory) throws IOException {
        Path doc = directory.resolve("round9-delivery.md");
        Files.writeString(
                doc,
                """
                # 交付清单

                **非真实模组语料**：制品由测试支撑构造，不是下载的真实制品。

                | 输入 | CAPABILITY_GAP |
                | --- | --- |
                | 构造制品 | 1 |
                """,
                StandardCharsets.UTF_8);

        assertEquals(List.of(), problemsOf(doc));
    }

    @Test
    void realCorpusDeclarationPasses(@TempDir Path directory) throws IOException {
        Path doc = directory.resolve("round9-delivery.md");
        Files.writeString(
                doc,
                """
                # 交付清单

                真实制品：appleskin-neoforge-mc1.21-3.0.9.jar，SHA-256 38b48dd6…，下载来源 https://modrinth.com/mod/appleskin

                | 输入 | CAPABILITY_GAP |
                | --- | --- |
                | 真实制品 | 0 |
                """,
                StandardCharsets.UTF_8);

        assertEquals(List.of(), problemsOf(doc));
    }

    private static List<Path> deliveryDocs(Path docs) throws IOException {
        if (!Files.isDirectory(docs)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(docs)) {
            return files.filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString();
                        return name.startsWith("round") && name.endsWith("-delivery.md");
                    })
                    .sorted()
                    .toList();
        }
    }

    private static List<String> problemsOf(Path doc) throws IOException {
        List<String> lines = Files.readAllLines(doc, StandardCharsets.UTF_8);
        List<String> problems = new ArrayList<>();
        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index);
            if (!isStatsTableHeader(line, index < lines.size() - 1 ? lines.get(index + 1) : "")) {
                continue;
            }
            int from = Math.max(0, index - LOOKBACK);
            String caption = String.join("\n", lines.subList(from, index));
            boolean claims = caption.contains(CAPTION_WINDOW) || caption.contains(OBSERVED_WORD);
            boolean declared = caption.contains(SIMULATED)
                    || (caption.contains("SHA-256") && caption.contains("下载来源"));
            if (!declared) {
                problems.add(doc.getFileName() + " 第 " + (index + 1) + " 行的统计表没有声明语料来源"
                        + "（必须写「" + SIMULATED + "」，或写出制品名、SHA-256 与下载来源）"
                        + (claims ? "；该表上方的说明使用了「拒绝率/实测」字样" : ""));
            }
        }
        return problems;
    }

    /**
     * 只把「表头 + 紧随其后的分隔行」当成统计表：正文单元格里提到 {@code CAPABILITY_GAP} 不算统计表，
     * 否则各类交付表里只要出现这个桶名就会被误判。
     */
    private static boolean isStatsTableHeader(String line, String nextLine) {
        if (!line.stripLeading().startsWith("|") || !nextLine.stripLeading().startsWith("|")) {
            return false;
        }
        boolean separator = nextLine.replace("|", "").replace("-", "").replace(":", "").strip().isEmpty();
        if (!separator) {
            return false;
        }
        for (String column : REQUIRED_FOR_STATS) {
            if (line.contains(column)) {
                return true;
            }
        }
        return false;
    }
}
