package dev.unimute.failure;

import java.util.Objects;

/**
 * 一条「未承载声明」的台账条目：制品整体仍然可用，但这条声明我们没做到。
 *
 * <p>存在的理由是 2026-11-29 的口径变更：{@code UNMAPPED_DECLARATIONS} 不再构成整件拒绝，
 * 但**放开的是整件拒绝，不是放开可见性**。因此每一条被放过的声明都必须留下这样一条记录——
 * 码、声明原文、来源位置齐全，再按码聚合计数进入加载报告。
 *
 * <p>构造即校验，且只做一件事：{@code code} 必须在 {@link CapabilityGapCodes} 里登记过。
 * 这条校验的意义在于堵住「为了让制品通过而随手编一个码」——没登记的码会让聚合表出现无法解释的行，
 * 而聚合表正是人复核降级结论的唯一入口。空文本一律拒绝：空白的声明或位置等于没有台账。
 *
 * @param code        能力缺口码，必须已在 {@link CapabilityGapCodes} 登记
 * @param declaration 声明原文（例如未映射的配置键、注解名、文件条目路径）
 * @param location    来源位置：制品内路径，或 {@code 类#成员@注解}
 * @param reason      为什么没承载；必须具体，不得写成「不支持」
 */
public record CapabilityGap(String code, String declaration, String location, String reason) {

    /** 理由的最小长度：与 {@link LoadRefusal} 的「拒绝理由不得空泛」同一口径。 */
    private static final int MIN_REASON_LENGTH = 8;

    public CapabilityGap {
        code = requireText(code, "gap.code");
        declaration = requireText(declaration, "gap.declaration");
        location = requireText(location, "gap.location");
        reason = requireText(reason, "gap.reason");
        if (!CapabilityGapCodes.isCapabilityGap(code)) {
            throw new IllegalArgumentException(
                    "能力缺口码未在 CapabilityGapCodes 登记，无法解释的缺口不许进台账: " + code);
        }
        if (reason.length() < MIN_REASON_LENGTH) {
            throw new IllegalArgumentException("缺口理由过短，属于空泛理由（需 ≥ " + MIN_REASON_LENGTH + " 字）: " + reason);
        }
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("缺口台账字段不得为空: " + field);
        }
        return value;
    }

    @Override
    public String toString() {
        return code + " " + declaration + " @ " + location + " —— " + reason;
    }

    /** 按码聚合的计数，供加载报告打印「N 条未承载」的分布；顺序由调用方决定，这里只保证不吞条目。 */
    public static java.util.Map<String, Integer> countByCode(Iterable<CapabilityGap> gaps) {
        Objects.requireNonNull(gaps, "gaps");
        java.util.Map<String, Integer> counts = new java.util.TreeMap<>();
        for (CapabilityGap gap : gaps) {
            counts.merge(gap.code(), 1, Integer::sum);
        }
        return java.util.Collections.unmodifiableMap(counts);
    }
}
