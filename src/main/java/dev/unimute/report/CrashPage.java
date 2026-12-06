package dev.unimute.report;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 崩溃/拒绝时给玩家的<b>一页纸</b>：结论、算谁的、证据、下一步、附带的文件，五段齐全，整页可复制。
 *
 * <h2>为什么是「一页文本」而不是一堆日志行</h2>
 *
 * <p>玩家遇到崩溃时的实际动作是把截图或整段文字贴到群里、贴给模组作者。日志满足不了这件事：
 * 里面既有我们的行也有游戏的行，读的人得先学会分辨。所以这一页的判据是<b>贴给别人时不需要解释</b>——
 * 它得自己说清：哪个制品、哪一类问题、证据是什么、下一步该找谁。
 *
 * <h2>四条写死的规矩</h2>
 *
 * <ol>
 *   <li><b>结论先行</b>：第一屏就写「这件没加载」还是「我们自己崩了」，不让人从证据里倒推；</li>
 *   <li><b>归类只有一个来源</b>：归属与指路全部取自 {@link Buckets}（它再取 {@code CodeLabels}/{@code HostCodes}），
 *       本类不自己判断谁的责任——两处判断必然漂移，而漂移的代价是玩家找错人；</li>
 *   <li><b>码只在括号里</b>：正文说人话，码放进「（码 X，条款 Y）」。玩家不需要先理解码名，
 *       但开发者复核时需要它；</li>
 *   <li><b>未登记的码不猜归属</b>：{@link Buckets.Zone#UNCLASSIFIED} 明说「还没算出来」，
 *       这一页在这种情况下只求助、不指路。</li>
 * </ol>
 *
 * <p>文本用 {@code \n} 换行、不含制表符与终端颜色：它要被复制进聊天框、issue、文本编辑器。
 */
public record CrashPage(Facts facts) {

    /** 落盘时用的固定文件名：与 {@code unimute-report.json} 并列，玩家交报告时一起给。 */
    public static final String FILE_NAME = "unimute-page.txt";

    /** 一页纸自身的格式版本：字段增减时改它，让读这份文本的脚本能分辨。 */
    public static final int PAGE_VERSION = 1;

    /** 两种终局：按条款没让进 vs 我们自己炸了。措辞与后续动作都不同。 */
    public enum Outcome {
        /** 带码拒绝：证据说这一件不该放行。 */
        REFUSED("这件模组这次没有加载"),
        /** 加载器崩溃：我们自己没兜住。 */
        CRASHED("加载器在运行中崩溃了");

        private final String headline;

        Outcome(String headline) {
            this.headline = headline;
        }

        /** 结论行用的人话。 */
        public String headline() {
            return headline;
        }
    }

    /**
     * 一页纸需要的全部事实。
     *
     * @param buildStamp   构建戳（窗口标题与启动日志首屏的同一串，例如 {@code Unimute dev (1.20.1) · 55a81f89}）
     * @param generatedAt  生成时刻（ISO-8601 UTC，调用方给，测试可定值）
     * @param outcome      拒绝还是崩溃
     * @param artifact     哪个制品；崩溃时还没定位到具体制品就写「(尚未定位到具体制品)」，不写空串
     * @param code         码；两张码表都没有时也照写，本页会把它归到「暂未归类」
     * @param subject      受影响的对象：{@code 类#成员}、模组 id 或注册项 id
     * @param evidence     证据原文：符号、声明、查过的表与 sha/覆盖/条目
     * @param witnesses    追加证据，每条一行；没有就是空列表（不是 null）
     * @param reportPath   加载报告路径（可能还没生成，照写，由读的人去看）
     * @param crashPath    崩溃记录路径；没有崩溃文件时写「(没有写出)」，不写空串
     * @param versions     本次运行的身份版本，形如 {@code minecraft=1.20.1}
     * @param otherFacts   这次运行的其它事实（件数、缺口数），一条一行
     */
    public record Facts(
            String buildStamp,
            String generatedAt,
            Outcome outcome,
            String artifact,
            String code,
            String subject,
            String evidence,
            List<String> witnesses,
            String reportPath,
            String crashPath,
            List<String> versions,
            List<String> otherFacts) {

        public Facts {
            requireText(buildStamp, "facts.buildStamp");
            requireText(generatedAt, "facts.generatedAt");
            Objects.requireNonNull(outcome, "facts.outcome");
            requireText(artifact, "facts.artifact");
            requireText(code, "facts.code");
            requireText(subject, "facts.subject");
            requireText(evidence, "facts.evidence");
            witnesses = List.copyOf(Objects.requireNonNull(witnesses, "facts.witnesses"));
            requireText(reportPath, "facts.reportPath");
            requireText(crashPath, "facts.crashPath");
            versions = List.copyOf(Objects.requireNonNull(versions, "facts.versions"));
            otherFacts = List.copyOf(Objects.requireNonNull(otherFacts, "facts.otherFacts"));
        }
    }

    public CrashPage {
        Objects.requireNonNull(facts, "page.facts");
    }

    /** 这一条算谁的（唯一来源是 {@link Buckets}）。 */
    public Buckets.Placement placement() {
        return Buckets.place(facts.code());
    }

    /**
     * 整页文本：固定顺序、固定分隔线，整段可复制。
     */
    public String text() {
        StringBuilder page = new StringBuilder();
        for (String line : lines()) {
            page.append(line).append('\n');
        }
        return page.toString();
    }

    /** 逐行视图：窗口要按行画，脚本要按行断言。 */
    public List<String> lines() {
        Buckets.Placement placement = placement();
        String rule = "=".repeat(64);
        String thin = "-".repeat(64);
        List<String> lines = new ArrayList<>();
        lines.add("Unimute 加载报告 · 一页纸");
        lines.add("构建 " + facts.buildStamp() + " · " + facts.generatedAt() + " UTC");
        lines.add(rule);
        lines.add("结论：" + facts.outcome().headline() + " —— " + facts.artifact());
        lines.add(rule);
        lines.add("");

        lines.add("一、发生了什么");
        lines.add("  " + placement.sentence() + explanation(placement));
        lines.add("  模组：" + facts.artifact());
        lines.add("  受影响的对象：" + facts.subject());
        lines.add("");

        lines.add("二、算谁的");
        lines.add("  这一条算「" + placement.zone().blamed() + "」。");
        lines.add("  " + placement.zone().meaning());
        lines.add("  四类归属这样读：能力缺口 = 加载器的；模组缺陷 = 作者的；冲突 = 两件模组之间；"
                + "环境 = 版本或前置对不上。");
        lines.add("");

        lines.add("三、证据（贴给别人时，这一段就是他们需要的）");
        lines.add("  " + facts.evidence());
        for (String witness : facts.witnesses()) {
            lines.add("  · " + witness);
        }
        lines.add("");

        lines.add("四、下一步");
        lines.add("  " + nextStep(placement));
        lines.add("");

        lines.add("五、附带的文件（贴给别人时一起给）");
        lines.add("  加载报告：" + facts.reportPath());
        lines.add("  崩溃记录：" + facts.crashPath());
        lines.add("");

        lines.add("六、这次运行");
        for (String version : facts.versions()) {
            lines.add("  " + version);
        }
        for (String fact : facts.otherFacts()) {
            lines.add("  " + fact);
        }
        lines.add(thin);
        lines.add(machineLine());
        return List.copyOf(lines);
    }

    /**
     * 「（码 X，条款 Y）」：码只在这里出现。未登记条款时省略条款那一半，不留一个空的 {@code 条款=}。
     */
    private String explanation(Buckets.Placement placement) {
        String clause = "-".equals(placement.clause()) ? "" : "，条款 " + placement.clause();
        return "（码 " + facts.code() + clause + "）";
    }

    /**
     * 下一步：人话在前，作者/台账那句话在后。
     *
     * <p>标签里的 {@code debt=<待分配>；} 是给台账用的前缀，玩家页上不留——它既不是给玩家的动作，
     * 也会让「你不用做任何事」这句话后面跟着一个看不懂的词。前缀之外的原文逐字保留，
     * 因为那里面常常写着「模组作者无需改动」这种读者必须知道的边界。
     */
    private String nextStep(Buckets.Placement placement) {
        String fix = placement.fix().replace("debt=<待分配>；", "").trim();
        boolean ours = placement.zone() == Buckets.Zone.OUR_DEBT
                || placement.zone() == Buckets.Zone.UNCLASSIFIED
                || placement.zone() == Buckets.Zone.OUR_DEFECT;
        if (fix.isEmpty()) {
            return placement.zone().action();
        }
        return ours ? placement.zone().action() + " " + fix : fix;
    }

    /**
     * 机器可读行：脚本按它判、报表按它聚合。字段值里不出现空格（码/桶/构建戳本身就没有）。
     */
    public String machineLine() {
        Buckets.Placement placement = placement();
        return "page=" + PAGE_VERSION
                + " outcome=" + facts.outcome().name()
                + " code=" + facts.code()
                + " zone=" + placement.zone().name()
                + " clause=" + placement.clause()
                + " build=" + facts.buildStamp().replace(" ", "_");
    }

    /** 未登记码的提示：这一页只能求助，交给它一句话说明「为什么这页没有指路」。 */
    public boolean registered() {
        return placement().registered();
    }

    /**
     * 把这一页写到 {@code directory/unimute-page.txt}（UTF-8、LF）。
     *
     * @return 写好的路径
     * @throws IOException 目录建不出来或写不进去——这一层不吞，由调用方带码拒绝，
     *                     因为「玩家以为有页面可交」比「当场知道写不进去」更贵
     */
    public Path write(Path directory) throws IOException {
        Objects.requireNonNull(directory, "directory");
        Files.createDirectories(directory);
        Path file = directory.resolve(FILE_NAME);
        Files.writeString(file, text(), StandardCharsets.UTF_8);
        return file;
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("一页纸的字段不得为空（省掉的那一段正是读的人要的）: " + field);
        }
    }
}
