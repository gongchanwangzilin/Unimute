package dev.unimute.failure;

import java.util.List;

/**
 * 把一条拒绝/缺口渲染成**四段齐全**的对外文本：归属、人话、证据、指路。
 *
 * <p>为什么要有这个类：今天同一件事有四个输出面（逐件判决行、启动摘要、模组屏、报告 JSON），
 * 每个面自己拼字符串，于是逐件判决行丢了 {@code clause}/{@code subject}、模组屏把码印在玩家脸前、
 * 报告里没有人话。**四段只在格式化器里拼一次**，四个面都调它，形状就不可能再分叉。
 *
 * <p>三段由 {@link CodeLabels} 提供（码 → 归属 / 人话 / 指路），一段由产出点提供（证据）。
 * 缺任何一段都抛——与 {@link LoadRefusal} 构造即校验同一口径：**缺段不是降级，是记账错了**。
 *
 * <p>校验的不是措辞好坏，而是「读的人能不能据此行动」：
 *
 * <ul>
 *   <li>人话不许出现码、类名、{@code null} 或「未知」——那些词对玩家没有信息；</li>
 *   <li>证据必须带一处「我们查过什么」（索引 / sha / 覆盖 / 条目 / 查过），因为「没找到」
 *       本身不是证据，找过才是；</li>
 *   <li>指路按归属有固定形状：我方债带台账编号且明说模组作者无需改动；模组缺陷必须点出要改的声明；
 *       冲突必须点出两边；环境必须点出装/升级/对齐哪一个。</li>
 * </ul>
 */
public final class RefusalLine {

    /** 证据的最小长度：与 {@link LoadRefusal} 的「理由不得空泛」同一口径（中文一字算一字）。 */
    public static final int MIN_EVIDENCE_LENGTH = 16;

    /** 证据里必须出现其一：证明我们这一侧真的去查了，而不是「没找到就算了」。 */
    private static final List<String> PROVENANCE_TOKENS =
            List.of("索引", "sha", "SHA", "provenance", "查过", "覆盖", "条目", "候选");

    private RefusalLine() {}

    /**
     * 一条要渲染的记录。字段与 {@link LoadRefusal} 对齐，外加两段由产出点负责的文本。
     *
     * @param machinePrefix 机器前缀，例如 {@code REFUSED create-1.20.1-0.5.1.f.jar}（脚本按它判）
     * @param code          稳定码名，必须已在 {@link CodeLabels} 登记
     * @param clause        条款号；环境类与事件类写 {@code "-"}
     * @param subject       受影响对象：{@code 类#成员} 或模组 id
     * @param evidence      证据原文：符号、查过的表、sha/覆盖、条数
     * @param fix          指路原文；形状由归属决定，见类注释
     */
    public record Record(
            String machinePrefix, String code, String clause, String subject, String evidence, String fix) {
        public Record {
            requireText(machinePrefix, "record.machinePrefix");
            requireText(code, "record.code");
            requireText(clause, "record.clause");
            requireText(subject, "record.subject");
            requireText(evidence, "record.evidence");
            requireText(fix, "record.fix");
        }
    }

    /**
     * 渲染四段文本（多行，一行一段）。
     *
     * @throws IllegalArgumentException 缺段、人话里带码、证据里没有「查过什么」、指路形状与归属不符
     */
    public static String format(Record record) {
        CodeLabels.Label label = CodeLabels.require(record.code());
        CodeLabels.requireSpeakable(label.player(), record.code());
        requireEvidence(record.evidence(), record.code());
        requireFixShape(label.owner(), record.fix(), record.code());

        StringBuilder text = new StringBuilder(record.machinePrefix());
        text.append(System.lineSeparator())
                .append("  code=")
                .append(label.owner().name())
                .append('/')
                .append(record.code())
                .append(" clause=")
                .append(record.clause())
                .append(" subject=")
                .append(record.subject())
                .append(System.lineSeparator())
                .append("  玩家: ")
                .append(label.player())
                .append(System.lineSeparator())
                .append("  证据: ")
                .append(record.evidence())
                .append(System.lineSeparator())
                .append("  指路: ")
                .append(record.fix());
        return text.toString();
    }

    /** 证据必须能让人独立复核：够长、带符号、带一处「我们查过什么」。 */
    private static void requireEvidence(String evidence, String code) {
        if (evidence.length() < MIN_EVIDENCE_LENGTH) {
            throw new IllegalArgumentException("证据过短，等于没有证据（需 ≥ " + MIN_EVIDENCE_LENGTH + " 字）: " + code);
        }
        boolean hasProvenance = PROVENANCE_TOKENS.stream().anyMatch(evidence::contains);
        if (!hasProvenance) {
            throw new IllegalArgumentException(
                    "证据里没有「我们查过什么」（索引/sha/覆盖/条目/查过/候选）：「没找到」不是证据: " + code);
        }
    }

    /** 指路按归属有固定形状：写错归属的指路，读者会照着错的方向修。 */
    private static void requireFixShape(CodeLabels.Owner owner, String fix, String code) {
        switch (owner) {
            case LOADER_DEBT -> {
                requireContains(fix, "debt=", code, "我方债的指路必须带台账编号");
                requireContains(fix, "无需改动", code, "我方债必须明说模组作者无需改动");
            }
            case MOD_DEFECT -> requireAnyOf(fix, List.of("改", "删掉", "补一份", "换成"), code,
                    "模组缺陷必须点出作者要改哪一处");
            case MOD_CONFLICT -> requireAnyOf(fix, List.of("去掉", "换成", "保留"), code,
                    "冲突必须点出玩家该去掉或换成哪一个");
            case ENVIRONMENT -> requireAnyOf(fix, List.of("装", "升级", "对齐", "调大"), code,
                    "环境类必须点出装/升级/对齐哪一个");
            case LOADER_DEFECT -> {
                requireContains(fix, "无需改动", code, "我方缺陷必须明说模组作者无需改动");
                requireContains(fix, "报告", code, "我方缺陷必须告诉玩家把报告交给我们");
            }
            case OBSERVATION -> requireContains(fix, "不需要", code, "观察类必须明说玩家不需要做什么");
        }
    }

    private static void requireContains(String fix, String token, String code, String message) {
        if (!fix.contains(token)) {
            throw new IllegalArgumentException(message + "（缺 \"" + token + "\"）: " + code);
        }
    }

    private static void requireAnyOf(String fix, List<String> tokens, String code, String message) {
        if (tokens.stream().noneMatch(fix::contains)) {
            throw new IllegalArgumentException(message + "（缺其中之一 " + tokens + "）: " + code);
        }
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("四段式字段不得为空: " + field);
        }
    }
}
