package dev.unimute.report;

import dev.unimute.failure.HostCodes;
import dev.unimute.failure.LoadReport;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 游戏内那一行「这个模组少了什么」：一件制品一条，人话，自带「还能不能玩」。
 *
 * <h2>为什么不能只写进日志</h2>
 *
 * <p>缺口是债，不是通过。玩家在游戏里遇到「某个功能没了」时，我们的日志里有一条
 * {@code MIXIN_TARGET_CLASS_UNRESOLVED}，但他不会去翻日志——他会去群里问「是不是你们的加载器坏了」，
 * 或者干脆卸载我们的加载器。这一行就是在那之前把话说到：<b>哪个模组、少了什么、还能不能玩</b>。
 *
 * <h2>三条判据</h2>
 *
 * <ol>
 *   <li><b>一条缺口一句话</b>：不聚合。把「3 条注入失败」压成一句，玩家就不知道少了哪个功能；</li>
 *   <li><b>人话来自 {@link Buckets}</b>（它再取 {@code CodeLabels}），本类不自己编措辞——
 *       屏幕、启动摘要、报告三处各编一次，迟早三种说法；</li>
 *   <li><b>算不出来是一个值</b>：报告里这一件结论为 {@code UNKNOWN} 时写「我们没算出来」，
 *       绝不写「没有缺口」——那是替自己撒谎，而且是玩家会照着做决定的那种谎。</li>
 * </ol>
 *
 * <p>逐条缺口的原文（码、声明、位置）留在 {@link LoadReport} 与报告文件里：这一行是给玩家的入口，
 * 不是证据本身。谁要复核，按 {@code code} 去报告里找同一件制品的那几条。
 */
public final class GapNotice {

    /** 结论算不出来时 {@link Row#gaps()} 的取值：与「0 条缺口」在数据里必须是两个值。 */
    public static final int UNCOMPUTED = -1;

    /**
     * 一件制品的这一行。
     *
     * @param artifact 制品文件名（报告里唯一的稳定标识）
     * @param modId    模组 id；报告没携带时是 {@link LoadReport.Identity#UNKNOWN}
     * @param gaps     缺口条数；结论算不出来时是 {@link #UNCOMPUTED}（-1，不是 0——0 是「确实没有」）
     * @param headline 人话：少了什么、整个没加载，或「我们没算出来」
     * @param playable 还能不能玩的那半句
     * @param code     让这一行成立的码；没有缺口时是 null
     */
    public record Row(String artifact, String modId, int gaps, String headline, String playable, String code) {
        public Row {
            requireText(artifact, "row.artifact");
            requireText(modId, "row.modId");
            requireText(headline, "row.headline");
            requireText(playable, "row.playable");
            if (gaps < UNCOMPUTED) {
                throw new IllegalArgumentException("缺口条数只有「0 条 / 正数 / -1 算不出来」三态: " + gaps);
            }
        }

        /** 屏幕上的那一行：{@code 模组 id（制品）：少了什么。还能不能玩}。 */
        public String line() {
            return "模组 " + modId + "（" + artifact + "）：" + headline + "。" + playable;
        }
    }

    private GapNotice() {}

    /**
     * 从加载报告算出逐件一行。
     *
     * @return 每件制品一行，顺序与报告的制品顺序一致（报告本身已按名字排序，确定性由它保证）
     */
    public static List<Row> rows(LoadReport report) {
        Objects.requireNonNull(report, "report");
        List<Row> rows = new ArrayList<>();
        for (LoadReport.Artifact artifact : report.artifacts()) {
            rows.add(row(artifact));
        }
        return List.copyOf(rows);
    }

    /**
     * 只有带缺口（或算不出来）的那几行：启动摘要与游戏内提示用这一批。
     *
     * <p>「全部生效」的制品不进这批，但它们仍然在 {@link #rows(LoadReport)} 里占一行——
     * 「没被提到」与「被算成没有缺口」是两件事。
     */
    public static List<Row> notices(LoadReport report) {
        List<Row> notices = new ArrayList<>();
        for (Row row : rows(report)) {
            if (row.gaps() != 0) {
                notices.add(row);
            }
        }
        return List.copyOf(notices);
    }

    private static Row row(LoadReport.Artifact artifact) {
        String modId = artifact.identity().modId();
        if (artifact.verdict() == LoadReport.Verdict.UNKNOWN) {
            return new Row(
                    artifact.name(),
                    modId,
                    UNCOMPUTED,
                    "加载器没有算出这一件有没有缺口（不是「没有缺口」）",
                    "加载器还无法判断功能是否正常，逐条原因见加载报告",
                    artifact.details().stream()
                            .filter(detail -> detail.code() != null)
                            .map(LoadReport.Detail::code)
                            .findFirst()
                            .orElse(HostCodes.UI_LOAD_REPORT_UNAVAILABLE));
        }
        List<LoadReport.Detail> losses = artifact.details().stream()
                .filter(detail -> detail.status().notEffective() || detail.status() == LoadReport.StepStatus.LOCATED)
                .toList();
        if (losses.isEmpty()) {
            return new Row(artifact.name(), modId, 0, "没有缺口，声明的功能全部生效", "游戏可以继续", null);
        }
        if (artifact.verdict() == LoadReport.Verdict.REFUSED) {
            return new Row(
                    artifact.name(),
                    modId,
                    losses.size(),
                    "这次整个没有加载：" + firstSentence(losses),
                    "这件模组的任何功能都不会生效",
                    losses.get(0).code());
        }
        return new Row(
                artifact.name(),
                modId,
                losses.size(),
                gapsHeadline(losses),
                "还能玩，缺的只是上面这几项",
                losses.get(0).code());
    }

    /**
     * 「少了 N 项能力：<第一条的人话>」，多条时如实补一句条数——只报第一条会把「少了三样」说成「少了一样」。
     */
    private static String gapsHeadline(List<LoadReport.Detail> losses) {
        String head = "少了 " + losses.size() + " 项能力：" + firstSentence(losses);
        return losses.size() == 1 ? head : head + "（另有 " + (losses.size() - 1) + " 条，逐条见加载报告）";
    }

    /**
     * 一条明细的玩家句子：有码走码表，没码照原文。
     *
     * <p>句末的句号去掉：这一句要嵌进「少了 N 项能力：…」，带着句号再接下一段会读成两句话，
     * 而下一段的开头（「游戏可以继续」）正来自标签原文，读起来像我们重复了一遍结论。
     */
    private static String firstSentence(List<LoadReport.Detail> losses) {
        LoadReport.Detail first = losses.get(0);
        String sentence = first.code() == null ? first.detail() : Buckets.place(first.code()).sentence();
        return sentence.endsWith("。") ? sentence.substring(0, sentence.length() - 1) : sentence;
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("缺口行字段不得为空: " + field);
        }
    }
}
