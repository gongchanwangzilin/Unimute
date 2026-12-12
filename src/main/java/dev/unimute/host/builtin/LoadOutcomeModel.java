package dev.unimute.host.builtin;

import dev.unimute.failure.HostCodes;
import dev.unimute.failure.LoadReport;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.ToIntFunction;

/**
 * 「本次加载放弃了什么」这一屏的唯一数据来源：从同一个 {@link LoadReport} 对象算出入口文案与逐条清单。
 *
 * <p><b>为什么单开这一个类。</b>入口按钮上的数字、清单屏里每一行、以及 {@code unimute-report.json} 里的
 * 计数必须来自同一个对象——三个地方各算一遍，迟早出现「按钮说 0 项、文件里 3 条」。
 * 所以这里不做任何扫描：缺口只数 {@link LoadReport} 里 {@link LoadReport.Kind#GAP} 的明细，
 * 拒绝只数 {@link LoadReport.Verdict#REFUSED} 的制品，**被拒的制品也必须占一行**（不该只列成功的）。
 *
 * <p><b>拿不到就写 UNKNOWN。</b>报告对象还没发布时（{@link #from} 收到空），本类给出一行 UNKNOWN 与一个码，
 * 不猜 0 也不省略——「0 项，一切正常」是最坏的假话，玩家会以为自己什么都没少。
 *
 * <p>本类不 import 任何 {@code net.minecraft.*}，也不碰反射：它测得了、也说得清。折行与分页都是纯函数，
 * 只有一个外部输入——「这一段文字有多宽」由调用方给（游戏里是字体宽度，测试里是字符数）。
 *
 * @param gaps        放弃的能力条数（缺口、定位到没落下、有意跳过、算不出来——制品级的拒绝不计入这里，
 *                    它们数在 {@code refused}）
 * @param refused     被拒的制品件数（报告里结论为 {@code REFUSED} 的那批）
 * @param unknown     算不出来的制品件数（报告里结论为 {@code UNKNOWN} 的那批）
 * @param unknownCode 算不出整屏时的码；能算出来时为 {@code null}
 */
public record LoadOutcomeModel(String headline, List<Row> rows, int gaps, int refused, int unknown, String unknownCode) {

    /** 续行缩进：折行后的第二行起，让人看得出它属于上一行。 */
    private static final String CONTINUATION_INDENT = "    ";

    /** 身份三样里没有携带的那几项：模组屏照实写「报告未携带」，并打一行 {@code UI_MODS_FIELD_UNKNOWN}。 */
    public static final String FIELD_MOD_ID = "modId";
    public static final String FIELD_MOD_VERSION = "modVersion";
    public static final String FIELD_AUTHORS = "authors";

    /**
     * 一件制品一行：{@code losses} 为空表示这一件没有放弃任何东西，{@code identity} 是报告携带的身份三样。
     *
     * <p>缺口存的是**逐条**（一件制品一条），不是拼好的一行：模组屏的详情要把每条单独画一行，
     * 而拼起来的那个串连「有几条」都得再数一遍。{@link #missing()} 只是给清单行用的拼接视图。
     */
    public record Row(
            String artifact, String loader, String status, List<String> losses, LoadReport.Identity identity) {

        public Row {
            requireText(artifact, "row.artifact");
            requireText(loader, "row.loader");
            requireText(status, "row.status");
            losses = List.copyOf(Objects.requireNonNull(losses, "row.losses"));
            Objects.requireNonNull(identity, "row.identity");
        }

        /** 这一件放弃了什么，拼成一行给清单屏用；没有放弃任何东西时是空串。 */
        public String missing() {
            return String.join("；", losses);
        }

        /** 清单屏上的一行：{@code 模组 [加载器] 状态 ← 码：人话}。 */
        public String line() {
            String prefix = artifact + " [" + loader + "] " + status;
            return losses.isEmpty() ? prefix : prefix + " ← " + missing();
        }

        /**
         * 报告没携带的身份字段（{@link #FIELD_MOD_ID} 等）。空列表表示三样都来自报告。
         *
         * <p>「没声明」与「我们读不懂」在数据里是两件事（{@link LoadReport.Identity} 的 javadoc），
         * 但对屏幕是同一个结局：这一格没有值可显示，所以照实写「报告未携带」，不拿制品文件名冒充。
         */
        public List<String> unknownIdentityFields() {
            List<String> unknown = new ArrayList<>(3);
            if (missingText(identity.modId())) {
                unknown.add(FIELD_MOD_ID);
            }
            if (missingText(identity.modVersion())) {
                unknown.add(FIELD_MOD_VERSION);
            }
            if (identity.authors().isEmpty()) {
                unknown.add(FIELD_AUTHORS);
            }
            return List.copyOf(unknown);
        }

        /**
         * 模组屏右侧的详情：制品名、加载器、状态、身份三样、缺口逐条。
         *
         * <p>顺序固定，缺口之前先写条数——「缺口:」后面空着会让人以为没有缺口。
         */
        public List<String> detailLines() {
            List<String> lines = new ArrayList<>();
            lines.add("制品: " + artifact);
            lines.add("加载器: " + loader);
            lines.add("状态: " + status);
            lines.add("模组 id: " + orUnknown(identity.modId()));
            lines.add("模组版本: " + orUnknown(identity.modVersion()));
            lines.add("作者: " + (identity.authors().isEmpty() ? UNCARRIED : String.join(", ", identity.authors())));
            if (losses.isEmpty()) {
                lines.add("缺口: 没有缺口，这一件全部生效");
                return List.copyOf(lines);
            }
            lines.add("缺口: " + losses.size() + " 条");
            for (String loss : losses) {
                lines.add("  · " + loss);
            }
            return List.copyOf(lines);
        }

        private String orUnknown(String value) {
            return missingText(value) ? UNCARRIED : value;
        }
    }

    /** 身份字段没有值时的显示文本：一个明确的词，不是空白。 */
    public static final String UNCARRIED = "报告未携带";

    /** 身份字段算不算「没有携带」：空串或 {@link LoadReport.Identity#UNKNOWN} 都算。 */
    private static boolean missingText(String value) {
        return value == null || value.isBlank() || LoadReport.Identity.UNKNOWN.equals(value);
    }

    public LoadOutcomeModel {
        requireText(headline, "model.headline");
        rows = List.copyOf(Objects.requireNonNull(rows, "model.rows"));
        if (gaps < 0 || refused < 0 || unknown < 0) {
            throw new IllegalArgumentException(
                    "计数不可能为负：gaps=" + gaps + " refused=" + refused + " unknown=" + unknown);
        }
    }

    /**
     * 由报告对象算出这一屏。
     *
     * @param report 本次加载的 {@link LoadReport}；{@link Optional#empty()} 表示这个对象还没发布
     */
    public static LoadOutcomeModel from(Optional<LoadReport> report) {
        Objects.requireNonNull(report, "report");
        if (report.isEmpty()) {
            return new LoadOutcomeModel(
                    "本次加载：UNKNOWN（加载报告对象不可用）",
                    List.of(),
                    0,
                    0,
                    0,
                    HostCodes.UI_LOAD_REPORT_UNAVAILABLE
                            + "（本次加载的 LoadReport 还没发布，所以算不出放弃了多少）");
        }
        LoadReport loaded = report.get();
        List<Row> rows = new ArrayList<>();
        int gaps = 0;
        for (LoadReport.Artifact artifact : loaded.artifacts()) {
            List<String> missing = new ArrayList<>();
            for (LoadReport.Detail detail : artifact.details()) {
                if (lost(detail)) {
                    missing.add(describe(detail));
                    if (detail.kind() != LoadReport.Kind.ARTIFACT) {
                        gaps++;
                    }
                }
            }
            rows.add(new Row(
                    artifact.name(), artifact.loader().name(), statusLabel(artifact.verdict()),
                    missing, artifact.identity()));
        }
        int refused = loaded.verdictCounts().getOrDefault(LoadReport.Verdict.REFUSED, 0);
        int unknown = loaded.verdictCounts().getOrDefault(LoadReport.Verdict.UNKNOWN, 0);
        return new LoadOutcomeModel(
                summary(gaps, refused, unknown, loaded.artifacts().size()), rows, gaps, refused, unknown, null);
    }

    /** 入口按钮的文案：数字与清单屏、与 {@code unimute-report.json} 是同一份。 */
    public String buttonLabel() {
        if (unknownCode != null) {
            return "加载报告：UNKNOWN";
        }
        return "加载报告：放弃 " + gaps + " 项能力 / 拒绝 " + refused + " 个模组";
    }

    /**
     * 模组屏左列第一行（报告摘要那一项）的文案：{@code Mods: <loaded>/<total> (gaps: N)}。
     *
     * <p>三个数**只从 {@link LoadReport.Summary} 取**，一行都不在这里再算：那一处是「进了多少 / 共多少 /
     * 带缺口多少」的唯一合成点（{@code LoadReport#summary()} 的 javadoc 写死了
     * 「{@code host/**} 只允许转发，不允许二次计算」）。界面自己减一遍，就多了一个与报告文件不一致的口径，
     * 而那时没人知道该信哪一个。
     *
     * <p><b>这里 {@code gaps} 是「有缺口的件数」，不是「放弃的能力条数」。</b>后者在详情面板里
     * （「Capabilities we gave up」），启动早期那一行写的是 {@code Gaps N items}（条）。
     * 同一个词根 {@code gap} 两处都在用，靠**量词**消歧：这里 {@code mods}（件），那里 {@code items}（条）。
     * 不发明新词——新词会让日志、码表、界面三处各叫一个名字。
     *
     * <p><b>搜索过滤不影响这一行</b>：它写的是这次加载的全体，不是当前筛出来的那几件。
     * 筛过以后显示成「3/15」会让人以为只加载了三件。
     */
    public static String countsLine(LoadReport.Summary summary) {
        Objects.requireNonNull(summary, "summary");
        return "Mods: " + summary.loaded() + "/" + summary.total() + " (gaps: " + summary.gaps() + " mods)";
    }

    /** 报告对象不可用时那一行：三个数全部 {@code UNKNOWN}，不写 0。 */
    public static String countsLineUnavailable() {
        return "Mods: UNKNOWN/UNKNOWN (gaps: UNKNOWN)";
    }

    /** 逐行文本：一行一件制品，被拒的也在里面。 */
    public List<String> lines() {
        if (rows.isEmpty()) {
            return List.of(unknownCode == null ? "本次加载没有记录任何制品" : unknownCode);
        }
        List<String> lines = new ArrayList<>(rows.size());
        for (Row row : rows) {
            lines.add(row.line());
        }
        return List.copyOf(lines);
    }

    /**
     * 屏幕上真正要画的行：先按宽度折行。
     *
     * <p>不截断：屏幕窄的时候一行会变成几行，而不是变成「前 40 个字加省略号」——被截掉的正好是
     * 「缺了什么」那一段人话，而那一段才是玩家要看的。折行只插入换行与缩进，不丢字符。
     *
     * @param measure  一段文字有多宽（游戏里是字体宽度，测试里可以直接用字符数）
     * @param maxWidth 一行最多多宽
     */
    public List<String> displayLines(ToIntFunction<String> measure, int maxWidth) {
        Objects.requireNonNull(measure, "measure");
        if (maxWidth <= 0) {
            throw new IllegalArgumentException("可用宽度必须为正：maxWidth=" + maxWidth);
        }
        List<String> wrapped = new ArrayList<>();
        for (String line : lines()) {
            wrapped.addAll(wrap(line, measure, maxWidth));
        }
        return List.copyOf(wrapped);
    }

    /**
     * 把一整行按宽度折开，续行加缩进。折行只可能发生在字符之间，原文的字符一个不丢。
     *
     * <p>单字符就超过宽度时仍然单独占一行：那种情况下再折也没有意义，丢字符才是真问题。
     */
    static List<String> wrap(String line, ToIntFunction<String> measure, int maxWidth) {
        Objects.requireNonNull(line, "line");
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int index = 0; index < line.length(); index++) {
            current.append(line.charAt(index));
            if (measure.applyAsInt(current.toString()) <= maxWidth) {
                continue;
            }
            // 这一行刚超宽：把最后一个字符挪到下一行，本行收尾（本行至少留一个字符，避免空行死循环）。
            if (current.length() == 1) {
                out.add(current.toString());
                current.setLength(0);
                continue;
            }
            current.setLength(current.length() - 1);
            out.add(current.toString());
            current.setLength(0);
            current.append(CONTINUATION_INDENT).append(line.charAt(index));
        }
        if (current.length() > 0) {
            out.add(current.toString());
        }
        if (out.isEmpty()) {
            out.add("");
        }
        return out;
    }

    /** 第 {@code page} 页（从 0 起）里要画的行：只切分，不改写、不丢行。 */
    public static List<String> page(List<String> display, int page, int rowsPerPage) {
        Objects.requireNonNull(display, "display");
        if (rowsPerPage <= 0) {
            throw new IllegalArgumentException("每页行数必须为正：rowsPerPage=" + rowsPerPage);
        }
        int pages = pageCount(display.size(), rowsPerPage);
        if (page < 0 || page >= pages) {
            throw new IllegalArgumentException(
                    "页码越界：page=" + page + " pages=" + pages + "（共 " + display.size() + " 行）");
        }
        int from = page * rowsPerPage;
        return List.copyOf(display.subList(from, Math.min(display.size(), from + rowsPerPage)));
    }

    /** 一屏能画几行：按可用高度与行高算，至少一行（算成零行等于这一屏什么都不显示）。 */
    public static int rowsPerPage(int availableHeight, int lineHeight) {
        if (lineHeight <= 0) {
            throw new IllegalArgumentException("行高必须为正：lineHeight=" + lineHeight);
        }
        return Math.max(1, availableHeight / lineHeight);
    }

    /** 总页数：零行也算一页（那一页写的是「算不出来」，不是空白）。 */
    public static int pageCount(int lines, int rowsPerPage) {
        if (rowsPerPage <= 0) {
            throw new IllegalArgumentException("每页行数必须为正：rowsPerPage=" + rowsPerPage);
        }
        if (lines <= 0) {
            return 1;
        }
        return (lines + rowsPerPage - 1) / rowsPerPage;
    }

    /** 这一条明细算不算「我们放弃了」：负例、定位到却没落下、有意跳过、算不出来，四种都算。 */
    private static boolean lost(LoadReport.Detail detail) {
        // 判据只有一处：{@link dev.unimute.host.LoadReportHandle#lost}。界面与日志上的判决行必须是同一个数。
        return dev.unimute.host.LoadReportHandle.lost(detail);
    }

    /** 一条损失的人话：{@code 码：subject → 理由}，码与理由都来自报告，本类不补任何字。 */
    private static String describe(LoadReport.Detail detail) {
        StringBuilder line = new StringBuilder();
        line.append(detail.code() == null ? "无码" : detail.code());
        line.append("：").append(detail.subject());
        if (detail.detail() != null) {
            line.append(" → ").append(detail.detail());
        }
        return line.toString();
    }

    /** 制品结论的显示文本：{@code FULLY_EFFECTIVE} 对玩家就是 PASS；部分生效要写明这是加载器的能力缺口。 */
    private static String statusLabel(LoadReport.Verdict verdict) {
        return switch (verdict) {
            case FULLY_EFFECTIVE -> "PASS";
            case PARTIALLY_EFFECTIVE -> "PARTIALLY_EFFECTIVE（加载器能力缺口）";
            case REFUSED -> "REFUSED";
            case UNKNOWN -> "UNKNOWN";
        };
    }

    private static String summary(int gaps, int refused, int unknown, int artifacts) {
        StringBuilder line = new StringBuilder("本次加载：放弃 " + gaps + " 项能力 / 拒绝 " + refused + " 个模组");
        line.append("（共 ").append(artifacts).append(" 件制品");
        if (unknown > 0) {
            line.append("，其中 ").append(unknown).append(" 件算不出来");
        }
        return line.append("）").toString();
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空：界面上省掉的字段等于隐藏");
        }
    }
}
