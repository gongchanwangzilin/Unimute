package dev.unimute.preflight.version;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * 一次判定的台账：三个结论 + 逐条证据 + 视野 + 用的是哪张表。**进台账**这件事是硬要求——
 * 三种结局都必须可计数、可回溯，不许只出现在一行日志里。
 *
 * <p>报表的形状固定为「结论行 + 证据行」，且每条结论行都带视野与跳过计数（{@code skipped=0} 也写出来）。
 * 读报表的人要能只凭这个文件回答三件事：这一件碰了什么、凭什么这么说、我们的眼睛看了多少。
 */
public record XVersionReport(
        String artifact,
        String sha256,
        String targetVersion,
        String namespace,
        SymbolTable.Identity table,
        List<SymbolTable.Prefix> coverage,
        Map<String, Object> tableSource,
        List<CompatibilityJudge.Judgement> judgements,
        int nestedJars) {

    public XVersionReport {
        Objects.requireNonNull(artifact, "artifact");
        Objects.requireNonNull(sha256, "sha256");
        Objects.requireNonNull(targetVersion, "targetVersion");
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(table, "table");
        coverage = List.copyOf(coverage);
        tableSource = Map.copyOf(tableSource);
        judgements = List.copyOf(judgements);
        refuseAffirmativeOnPartialView(judgements);
    }

    /**
     * 肯定结论不许落在不完整的视野上——**在这里抛，是因为它在判定侧本来就不可能发生**。
     *
     * <p>判定侧（{@code CompatibilityJudge#finish}）已经把「看过一部分」分成半肯定那一档，所以这条断言
     * 抓的是**将来有人把 {@code finish} 改回去**：只要有人让「核过 909 条、还有 637 条没核」再配上
     * 「它调用的东西在这个版本里都存在」，台账就写不出来。按码聚合的通过率只认台账，所以这条断言
     * 就是「半肯定永远不会被读成干净通过」的落地点——比在报表侧加一个布尔可靠，因为布尔可以被忽略。
     */
    private static void refuseAffirmativeOnPartialView(List<CompatibilityJudge.Judgement> judgements) {
        for (CompatibilityJudge.Judgement judgement : judgements) {
            boolean affirmativeOnPartial = XVersionCodes.isAffirmative(judgement.verdict())
                    && judgement.view().completeness() == ViewCoverage.Completeness.INCOMPLETE;
            if (affirmativeOnPartial) {
                throw new IllegalStateException("肯定结论落在不完整视野上：" + judgement.id() + " " + judgement.verdict()
                        + " " + judgement.view().describe() + "——没核完的部分不许算通过");
            }
        }
    }

    /**
     * 行标记，**刻意长得不像码**：码是 {@code XV_…} 全大写，而按 {@code XV_[A-Z0-9_]+} 抓码的脚本
     * 会把行标记也算成码。第一版就踩了这一下——码表对账的用例把 {@code XV_RESULT} 当成了未登记码。
     * 行标记不是判决，进不了按码聚合。
     */
    private static final String RESULT = "xver-result";

    /** 一行 = 一条证据；码在前，符号与位置在后。 */
    private static final String FINDING = "xver-finding";

    /** stdout 的判决块：第一行是总览，随后每个判定一行，再随后逐条证据。 */
    public List<String> lines() {
        List<String> lines = new ArrayList<>();
        lines.add(RESULT + " artifact=" + artifact + " sha256=" + sha256.substring(0, 8)
                + " target=" + targetVersion + " namespace=" + namespace
                + " table=" + table.version() + "/" + table.namespace() + "@" + table.sha256().substring(0, 8)
                + " classes=" + table.classes() + " members=" + table.members()
                + " hierarchy=" + (table.hierarchy() ? "present" : "absent")
                + " nested=" + nestedJars
                + " coverage=" + coverageText());
        for (CompatibilityJudge.Judgement judgement : judgements) {
            lines.add("xver-judgement id=" + judgement.id() + " verdict=" + judgement.verdict()
                    + " label=" + XVersionCodes.label(judgement.verdict())
                    + " " + judgement.view().describe()
                    + " skipped=" + skippedText(judgement.skipped())
                    + " findings=" + judgement.findings().size());
            for (CompatibilityJudge.Finding finding : judgement.findings()) {
                lines.add(FINDING + " judgement=" + judgement.id() + " code=" + finding.code()
                        + " symbol=" + finding.symbol() + " where=" + finding.where()
                        + " evidence=" + finding.evidence());
            }
        }
        return List.copyOf(lines);
    }

    /** 覆盖声明的一行文本：`前缀(成员完整/仅类名)`，让「否定凭什么成立」跟着结论一起走。 */
    private String coverageText() {
        StringBuilder text = new StringBuilder();
        for (SymbolTable.Prefix prefix : coverage) {
            if (text.length() > 0) {
                text.append(',');
            }
            text.append(prefix.prefix().isEmpty() ? "(其余)" : prefix.prefix())
                    .append(prefix.members() ? "(成员完整)" : "(仅类名)");
        }
        return text.toString();
    }

    /** 一行总账：按码聚合（报表侧只认码，不认散文）。 */
    public String summaryLine() {
        Map<String, Integer> counts = codeCounts();
        StringBuilder text = new StringBuilder("xver-summary artifact=" + artifact
                + " target=" + targetVersion + " namespace=" + namespace);
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            text.append(' ').append(entry.getKey()).append('=').append(entry.getValue());
        }
        text.append(" skipped=").append(totalSkipped());
        return text.toString();
    }

    /** 码 → 条数（结论码与证据码分开统计，同一个码即可区分是谁）。 */
    public Map<String, Integer> codeCounts() {
        Map<String, Integer> counts = new TreeMap<>();
        for (CompatibilityJudge.Judgement judgement : judgements) {
            counts.merge(judgement.verdict(), 1, Integer::sum);
            for (CompatibilityJudge.Finding finding : judgement.findings()) {
                counts.merge(finding.code(), 1, Integer::sum);
            }
        }
        return counts;
    }

    public int totalSkipped() {
        int total = 0;
        for (CompatibilityJudge.Judgement judgement : judgements) {
            for (int count : judgement.skipped().values()) {
                total += count;
            }
        }
        return total;
    }

    private static String skippedText(Map<String, Integer> skipped) {
        if (skipped.isEmpty()) {
            return "0";
        }
        StringBuilder text = new StringBuilder();
        new TreeMap<>(skipped).forEach((reason, count) -> {
            if (text.length() > 0) {
                text.append(',');
            }
            text.append(reason).append(':').append(count);
        });
        return text.toString();
    }

    /** 台账 JSON。键固定，缺的写 0/空数组——读者不必区分「没有」与「没写」。 */
    public Map<String, Object> toJson() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("artifact", artifact);
        root.put("sha256", sha256);
        root.put("targetVersion", targetVersion);
        root.put("namespace", namespace);
        Map<String, Object> tableJson = new LinkedHashMap<>();
        tableJson.put("version", table.version());
        tableJson.put("namespace", table.namespace());
        tableJson.put("sha256", table.sha256());
        tableJson.put("classes", table.classes());
        tableJson.put("members", table.members());
        tableJson.put("hierarchy", table.hierarchy() ? "present" : "absent");
        List<Object> coverageJson = new ArrayList<>();
        for (SymbolTable.Prefix prefix : coverage) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("prefix", prefix.prefix());
            entry.put("members", prefix.members());
            coverageJson.add(entry);
        }
        tableJson.put("coverage", coverageJson);
        tableJson.put("source", tableSource);
        root.put("table", tableJson);
        List<Object> judgementJson = new ArrayList<>();
        for (CompatibilityJudge.Judgement judgement : judgements) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("id", judgement.id());
            entry.put("verdict", judgement.verdict());
            entry.put("verdictLabel", XVersionCodes.label(judgement.verdict()));
            entry.put("verdictOwner", XVersionCodes.ownerOf(judgement.verdict()).name());
            entry.put("decisive", judgement.decisive());
            entry.put("view", judgement.view().toJson());
            entry.put("skipped", new TreeMap<>(judgement.skipped()));
            List<Object> findings = new ArrayList<>();
            for (CompatibilityJudge.Finding finding : judgement.findings()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("code", finding.code());
                row.put("label", XVersionCodes.label(finding.code()));
                row.put("owner", XVersionCodes.ownerOf(finding.code()).name());
                row.put("symbol", finding.symbol());
                row.put("where", finding.where());
                row.put("evidence", finding.evidence());
                findings.add(row);
            }
            entry.put("findings", findings);
            judgementJson.add(entry);
        }
        root.put("judgements", judgementJson);
        root.put("codeCounts", new TreeMap<>(codeCounts()));
        root.put("skippedTotal", totalSkipped());
        // JiJ（jar-in-jar）里也有类要判：0 也写出来，读者才分得清「没有嵌套 jar」与「没展开」。
        root.put("nestedJars", nestedJars);
        return root;
    }

    /** 写台账；目录不存在就建。**不吞异常**：写不出去就是写不出去。 */
    public void write(Path file) throws IOException {
        Objects.requireNonNull(file, "file");
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            java.nio.file.Files.createDirectories(parent);
        }
        ObjectMapper mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
        mapper.writeValue(file.toFile(), toJson());
    }
}
