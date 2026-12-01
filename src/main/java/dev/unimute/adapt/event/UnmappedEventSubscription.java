package dev.unimute.adapt.event;

import java.util.Objects;

/**
 * 一条无法映射的事件订阅。刻意保留规则编号、字段名与原始形态：调用方据此生成拒绝记录，
 * 审查者据此复现，而不是只拿到一句「不支持」。
 *
 * @param rule 命中的规则编号
 * @param field 出问题的字段（一般与 {@link EventRule#field()} 相同）
 * @param shape 出问题的源码形态，压缩空白后截断
 * @param reason 为什么该形态不在能力白名单内
 * @param sourceRef 来源引用，形如 {@code ModLifecycle.java:12}
 * @param code 产出这条记录的缺口码。默认 {@link #DEFAULT_CODE}；调用方**知道更具体的原因**时给更具体的码
 *             （例如「我们按裁定永不派发这个事件类型」与「派发路径还没接上」不是一件事，混成一个码
 *             玩家就分不出「我们选择不做」与「我们漏了」）
 */
public record UnmappedEventSubscription(
        EventRule rule, String field, String shape, String reason, String sourceRef, String code) {

    /** 通用码：认不出的订阅形态（适配面还没覆盖到）。 */
    public static final String DEFAULT_CODE = dev.unimute.failure.CapabilityGapCodes.Code.EVENT_UNMAPPED.code();

    public UnmappedEventSubscription {
        Objects.requireNonNull(rule, "unmapped.rule");
        requireText(field, "unmapped.field");
        requireText(shape, "unmapped.shape");
        requireText(reason, "unmapped.reason");
        requireText(sourceRef, "unmapped.sourceRef");
        requireText(code, "unmapped.code");
    }

    /** 只给通用码的旧形态：语义与 {@link #DEFAULT_CODE} 相同，不是另一种结论。 */
    public UnmappedEventSubscription(
            EventRule rule, String field, String shape, String reason, String sourceRef) {
        this(rule, field, shape, reason, sourceRef, DEFAULT_CODE);
    }

    /** 一行可读消息：规则编号、字段、形态、理由与位置。 */
    public String message() {
        return rule.id() + " " + field + " [" + shape + "] " + reason + " @" + sourceRef;
    }

    private static void requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空白");
        }
    }
}
