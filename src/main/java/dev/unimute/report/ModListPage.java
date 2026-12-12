package dev.unimute.report;

import dev.unimute.failure.LoadReport;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 启动前的模组列表：一行一件，写清来源格式、缺口数、开关，以及<b>被谁关的</b>。
 *
 * <h2>为什么要有这一页</h2>
 *
 * <p>玩家装模组时做的第一个判断是「这件要不要留着」。我们此前的界面只在<b>加载完之后</b>才说话
 * （Mods 屏读的是加载报告），于是「关掉它」这件事要么靠手动删 jar、要么靠冲突裁决弹窗——
 * 两种都不是「我想关一个正常模组试试」。
 *
 * <h2>「禁用」的判据是报告说什么，不是我们以为</h2>
 *
 * <p>禁用必须真的不加载。这一条不能靠「我们调了移动文件的代码」自证：文件动过了、包装层没读到，
 * 报告里照样会出现这一件进了运行期。所以本页把<b>两边的说法对起来</b>：
 *
 * <ul>
 *   <li>禁用了、报告里也确实没有它 → 正常；</li>
 *   <li>禁用了、报告里它却生效了一部分或全部 → 一行 {@link #CODE_DISABLED_BUT_LOADED}：
 *       玩家的禁用没生效，这是我们的缺陷，不是他操作错了；</li>
 *   <li>禁用了、报告里算不出来它有没有进运行期 → 一行 {@link #CODE_DISABLED_LOAD_UNPROVEN}：
 *       我们不写「已禁用」冒充事实。</li>
 * </ul>
 *
 * <p>这两个码跟着产出点走（与本包以外的码表还没合并登记，已提主导者）：
 * 登记一个码就要有产出点，新增产出点就要登记——只有一边的码不是契约，是注释。
 */
public final class ModListPage {

    /** 禁用清单里有这一件，但报告说它进了运行期：禁用没生效。归我方缺陷。 */
    public static final String CODE_DISABLED_BUT_LOADED = "DISABLED_BUT_LOADED";

    /** 禁用清单里有这一件，但报告算不出来它到底有没有进运行期。归我方记账。 */
    public static final String CODE_DISABLED_LOAD_UNPROVEN = "DISABLED_LOAD_UNPROVEN";

    /** 报告没携带身份三样时屏幕上的写法：一个明确的词，不是空白。 */
    public static final String UNCARRIED = "报告未携带";

    /** 制品来源格式。**按来源格式作答**：Fabric 料答 Fabric，Forge 料答 Forge。 */
    public enum Format {
        FABRIC("Fabric"),
        FORGE("Forge"),
        NEOFORGE("NeoForge"),
        /** 判不出来源。今天的 {@link LoadReport.Loader} 只有这四档，我们自己的格式还没有独立取值。 */
        UNKNOWN("判不出来源");

        private final String label;

        Format(String label) {
            this.label = label;
        }

        /** 表里那一栏。 */
        public String label() {
            return label;
        }

        static Format of(LoadReport.Loader loader) {
            return switch (loader) {
                case FABRIC -> FABRIC;
                case FORGE -> FORGE;
                case NEOFORGE -> NEOFORGE;
                case UNKNOWN -> UNKNOWN;
            };
        }
    }

    /**
     * 一件被禁用的制品。
     *
     * @param artifact 制品文件名
     * @param by       谁禁的：{@code 你} / {@code 冲突裁决} / {@code 依赖闭包}
     * @param reason   为什么禁；空泛的理由等于没有理由
     */
    public record Disabled(String artifact, String by, String reason) {
        public Disabled {
            requireText(artifact, "disabled.artifact");
            requireText(by, "disabled.by");
            requireText(reason, "disabled.reason");
        }
    }

    /**
     * 列表里的一行。
     *
     * @param artifact 制品文件名
     * @param modId    模组 id；报告没携带时是 {@link #UNCARRIED}
     * @param version  模组版本；报告没携带时是 {@link #UNCARRIED}
     * @param format   来源格式
     * @param gaps     缺口条数；算不出来时是 {@link GapNotice#UNCOMPUTED}
     * @param disabled 禁用清单里的那一条；没禁用时为 null
     * @param code     这一行的异常事实（禁用没生效 / 算不出来）；正常时为 null
     */
    public record Row(
            String artifact,
            String modId,
            String version,
            Format format,
            int gaps,
            Disabled disabled,
            String code) {
        public Row {
            requireText(artifact, "row.artifact");
            requireText(modId, "row.modId");
            requireText(version, "row.version");
            Objects.requireNonNull(format, "row.format");
            if (gaps < GapNotice.UNCOMPUTED) {
                throw new IllegalArgumentException("缺口条数只有「0 / 正数 / -1」三态: " + gaps);
            }
        }

        /** 开 / 关那一栏。 */
        public String switchLabel() {
            if (disabled == null) {
                return "已启用";
            }
            return "已禁用（" + disabled.by() + "：" + disabled.reason() + "）";
        }

        /** 表里的那一行：{@code [ 1] modId version format 缺口 N 已启用}。 */
        public String line(int index) {
            return String.format(
                    "[%2d] %-24s %-14s %-10s 缺口 %-2s %s",
                    index,
                    modId,
                    version,
                    format.label(),
                    gaps == GapNotice.UNCOMPUTED ? "?" : Integer.toString(gaps),
                    switchLabel());
        }
    }

    private ModListPage() {}

    /**
     * 读禁用清单（{@code DisabledMods} 写的那一份），给界面显示「哪几件被禁、被谁禁的」。
     *
     * <p>字段名与 {@code host/arbitration/DisabledMods} 的清单逐字一致；那边改了这边必须跟着改，
     * 所以解析只做一次、只在这里，不散到界面里。
     *
     * @throws java.io.IOException 清单读不出来——由调用方决定显示什么，不许当成「没有禁用」
     */
    public static List<Disabled> readManifest(Path manifest) throws java.io.IOException {
        Objects.requireNonNull(manifest, "manifest");
        com.fasterxml.jackson.databind.JsonNode root = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(java.nio.file.Files.readString(manifest, java.nio.charset.StandardCharsets.UTF_8));
        List<Disabled> entries = new ArrayList<>();
        for (com.fasterxml.jackson.databind.JsonNode entry : root.path("entries")) {
            String artifact = entry.path("artifact").asText("");
            String reason = entry.path("reason").asText("");
            if (artifact.isBlank()) {
                // 空制品名不是「没有这一条」，是清单写坏了：屏幕上要看得见，不能被静默跳过。
                entries.add(new Disabled(
                        "(清单这一条没写制品名)", "清单（写坏了）", "这一条缺 artifact 字段，无法对应到文件"));
                continue;
            }
            entries.add(new Disabled(artifact, "你（模组列表里关掉的）",
                    reason.isBlank() ? "清单里没写原因" : reason));
        }
        return List.copyOf(entries);
    }

    /**
     * 从加载报告 + 禁用清单算出逐行。
     *
     * <p>禁用清单里出现、报告里却没有的制品<b>也要占一行</b>（它的状态是「已禁用」）：
     * 一份列表少了一件装着的模组，玩家会以为文件没了。
     */
    public static List<Row> rows(LoadReport report, List<Disabled> disabled) {
        Objects.requireNonNull(report, "report");
        Map<String, Disabled> byArtifact = new LinkedHashMap<>();
        for (Disabled entry : disabled) {
            if (byArtifact.put(entry.artifact(), entry) != null) {
                throw new IllegalArgumentException("同一件制品在禁用清单里出现两次: " + entry.artifact());
            }
        }
        List<Row> rows = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (LoadReport.Artifact artifact : report.artifacts()) {
            seen.add(artifact.name());
            rows.add(row(artifact, byArtifact.get(artifact.name())));
        }
        for (Disabled entry : byArtifact.values()) {
            if (!seen.contains(entry.artifact())) {
                rows.add(new Row(entry.artifact(), UNCARRIED, UNCARRIED, Format.UNKNOWN,
                        GapNotice.UNCOMPUTED, entry, null));
            }
        }
        return List.copyOf(rows);
    }

    private static Row row(LoadReport.Artifact artifact, Disabled disabled) {
        String code = null;
        if (disabled != null) {
            code = switch (artifact.verdict()) {
                case FULLY_EFFECTIVE, PARTIALLY_EFFECTIVE -> CODE_DISABLED_BUT_LOADED;
                case UNKNOWN -> CODE_DISABLED_LOAD_UNPROVEN;
                case REFUSED -> null;
            };
        }
        int gaps = artifact.verdict() == LoadReport.Verdict.UNKNOWN
                ? GapNotice.UNCOMPUTED
                : (int) artifact.details().stream()
                        .filter(detail -> detail.status().notEffective()
                                || detail.status() == LoadReport.StepStatus.LOCATED)
                        .count();
        return new Row(
                artifact.name(),
                carried(artifact.identity().modId()),
                carried(artifact.identity().modVersion()),
                Format.of(artifact.loader()),
                gaps,
                disabled,
                code);
    }

    /** 报告没携带就说没携带：拿制品文件名冒充模组 id 会让玩家去搜一个不存在的东西。 */
    private static String carried(String value) {
        return value == null || value.isBlank() || LoadReport.Identity.UNKNOWN.equals(value) ? UNCARRIED : value;
    }

    /**
     * 整页文本：表头、逐行、汇总、异常事实。
     *
     * <p>汇总里「禁用 N 件」是<b>禁用清单的件数</b>，不是「报告里没出现的件数」——后者会把
     * 「被拒了」也算进禁用，而这两件事的后续动作完全不同（一个恢复即可，一个要找作者）。
     */
    public static String text(List<Row> rows) {
        List<String> lines = new ArrayList<>();
        int disabledCount = 0;
        for (Row row : rows) {
            if (row.disabled() != null) {
                disabledCount++;
            }
        }
        lines.add("Unimute 模组列表 · 启动前");
        lines.add("共 " + rows.size() + " 件，启用 " + (rows.size() - disabledCount) + " 件，禁用 " + disabledCount + " 件");
        lines.add("-".repeat(96));
        for (int index = 0; index < rows.size(); index++) {
            lines.add(rows.get(index).line(index + 1));
        }
        lines.add("-".repeat(96));
        boolean anyCode = false;
        for (Row row : rows) {
            if (row.code() != null) {
                anyCode = true;
                lines.add(note(row));
            }
        }
        if (!anyCode) {
            lines.add("没有异常：禁用的每一件都没有进运行期，缺口逐条见加载报告");
        }
        return String.join("\n", lines) + "\n";
    }

    private static String note(Row row) {
        if (CODE_DISABLED_BUT_LOADED.equals(row.code())) {
            return row.artifact() + "：你禁用了它，但报告说它仍然进了运行期（码 " + row.code()
                    + "）。这是加载器的缺陷，不是你的操作错了——请把这一页和加载报告交给加载器开发者。";
        }
        return row.artifact() + "：你禁用了它，但报告算不出来它到底有没有进运行期（码 " + row.code()
                + "）。加载器不会把它写成「已禁用」冒充事实。";
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("模组列表字段不得为空: " + field);
        }
    }
}
