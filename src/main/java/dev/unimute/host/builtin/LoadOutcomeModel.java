package dev.unimute.host.builtin;

import dev.unimute.failure.LoadReport;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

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
 * <p>本类不 import 任何 {@code net.minecraft.*}，也不碰反射：它测得了、也说得清。
 *
 * @param gaps        放弃的能力条数（报告里状态为缺口的那批明细）
 * @param refused     被拒的制品件数（报告里结论为 {@code REFUSED} 的那批）
 * @param unknown     算不出来的制品件数（报告里结论为 {@code UNKNOWN} 的那批）
 * @param unknownCode 算不出整屏时的码；能算出来时为 {@code null}
 */
public record LoadOutcomeModel(String headline, List<Row> rows, int gaps, int refused, int unknown, String unknownCode) {

    /** 报告取不到时的码：屏幕与按钮上都要出现它，而不是留白。 */
    public static final String REPORT_UNAVAILABLE = "UI_LOAD_REPORT_UNAVAILABLE";

    /** 一件制品一行；{@code missing} 为空串表示这一件没有放弃任何东西。 */
    public record Row(String artifact, String loader, String status, String missing) {

        public Row {
            requireText(artifact, "row.artifact");
            requireText(loader, "row.loader");
            requireText(status, "row.status");
            Objects.requireNonNull(missing, "row.missing");
        }

        /** 清单屏上的一行：{@code 模组 [加载器] 状态 ← 码：人话}。 */
        public String line() {
            String prefix = artifact + " [" + loader + "] " + status;
            return missing.isEmpty() ? prefix : prefix + " ← " + missing;
        }
    }

    public LoadOutcomeModel {
        requireText(headline, "model.headline");
        rows = List.copyOf(Objects.requireNonNull(rows, "model.rows"));
        if (gaps < 0 || refused < 0 || unknown < 0) {
            throw new IllegalArgumentException("计数不可能为负：gaps=" + gaps + " refused=" + refused + " unknown=" + unknown);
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
                    REPORT_UNAVAILABLE + "（本次加载的 LoadReport 还没发布，所以算不出放弃了多少）");
        }
        LoadReport loaded = report.get();
        List<Row> rows = new ArrayList<>();
        int gaps = 0;
        for (LoadReport.Artifact artifact : loaded.artifacts()) {
            List<String> missing = new ArrayList<>();
            for (LoadReport.Detail detail : artifact.details()) {
                if (detail.kind() == LoadReport.Kind.GAP && detail.status() == LoadReport.StepStatus.GAP) {
                    gaps++;
                }
                if (lost(detail)) {
                    missing.add(describe(detail));
                }
            }
            rows.add(new Row(
                    artifact.name(), artifact.loader().name(), statusLabel(artifact.verdict()),
                    String.join("；", missing)));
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

    /** 清单屏逐行文本：一行一件制品，被拒的也在里面。 */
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
     * 一屏能画几行：按可用高度与行高算，至少一行。
     *
     * <p>不在本类里假设任何窗口尺寸：行高与可用高度由调用方给，本类只做除法，好让「一屏放几行」
     * 这件事测得了。
     */
    public static int rowsPerPage(int availableHeight, int lineHeight) {
        if (lineHeight <= 0) {
            throw new IllegalArgumentException("行高必须为正：lineHeight=" + lineHeight);
        }
        return Math.max(1, availableHeight / lineHeight);
    }

    /**
     * 第 {@code page} 页（从 0 起）的行。
     *
     * <p>页码越界时抛：屏幕上出现空白页而没有任何交代，与静默丢掉那些缺口是一回事。
     */
    public List<String> page(int page, int rowsPerPage) {
        List<String> all = lines();
        if (rowsPerPage <= 0) {
            throw new IllegalArgumentException("每页行数必须为正：rowsPerPage=" + rowsPerPage);
        }
        int pages = pageCount(all.size(), rowsPerPage);
        if (page < 0 || page >= pages) {
            throw new IllegalArgumentException("页码越界：page=" + page + " pages=" + pages + "（共 " + all.size() + " 行）");
        }
        int from = page * rowsPerPage;
        return List.copyOf(all.subList(from, Math.min(all.size(), from + rowsPerPage)));
    }

    /** 总页数：零行也算一页（那一页写的是「结果是算出来的，不是没有」）。 */
    public static int pageCount(int lines, int rowsPerPage) {
        if (lines <= 0) {
            return 1;
        }
        return (lines + rowsPerPage - 1) / rowsPerPage;
    }

    public int pages(int rowsPerPage) {
        return pageCount(lines().size(), rowsPerPage);
    }

    /** 这一条明细算不算「我们放弃了」：负例、定位到却没落下、有意跳过、算不出来，四种都算。 */
    private static boolean lost(LoadReport.Detail detail) {
        return detail.status().negative()
                || detail.status() == LoadReport.StepStatus.LOCATED
                || detail.status() == LoadReport.StepStatus.SKIPPED
                || detail.status() == LoadReport.StepStatus.UNKNOWN;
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

    /** 制品结论的显示文本：{@code FULLY_EFFECTIVE} 对玩家就是 PASS；部分生效要写明这是我们自己的债。 */
    private static String statusLabel(LoadReport.Verdict verdict) {
        return switch (verdict) {
            case FULLY_EFFECTIVE -> "PASS";
            case PARTIALLY_EFFECTIVE -> "PARTIALLY_EFFECTIVE（我方债）";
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
