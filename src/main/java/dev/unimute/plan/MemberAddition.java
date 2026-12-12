package dev.unimute.plan;

import java.util.Objects;

/**
 * 一条「某单元往某 owner 上新增了一个成员」的事实。
 *
 * <p>它是计划期唯一性的输入，不是判决。{@code rank} 由调用方按确定性全序（档位 → 依赖层深 → 制品文件名 →
 * mod id）赋好：**rank 大的那一方被改名**，rank 小的保留原名。排名不进指纹（指纹只认单元身份），
 * 所以「今天谁被改」由落盘决定而不是由本次排名决定——见 {@link MemberNamespacePlan#decide}。
 *
 * @param unitId        单元标识（与 {@code UmIr.LoadUnit#unitId()} 同一套取值）
 * @param artifact      制品文件名（只用于证据与排序）
 * @param identity      身份串 {@code modId@version#sha12}：进指纹，标识「这一方是谁」
 * @param rank          确定性排序位次（大者被改）
 * @param key           成员身份键
 * @param sourceRef     这条事实的来处（混合类#成员），读台账的人据此复查
 * @param renamable     是否属于「可以改名」的类别；false 表示命中四类禁止项之一（覆写/接口/<init>/@Shadow）
 */
public record MemberAddition(
        String unitId, String artifact, String identity, int rank, MemberKey key, String sourceRef, boolean renamable) {

    public MemberAddition {
        requireText(unitId, "memberAddition.unitId");
        requireText(artifact, "memberAddition.artifact");
        requireText(identity, "memberAddition.identity");
        Objects.requireNonNull(key, "memberAddition.key");
        requireText(sourceRef, "memberAddition.sourceRef");
        if (rank < 0) {
            throw new IllegalArgumentException("memberAddition.rank 不得为负：" + rank);
        }
    }

    /** 一条不可改名的登记（用于把禁止项原样带进风险行）。 */
    public MemberAddition asUnrenamable(String why) {
        return new MemberAddition(unitId, artifact, identity, rank, key, sourceRef + "（" + why + "）", false);
    }

    private static void requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " 不得为空");
        }
    }
}
