package dev.unimute.adapt.client;

import java.util.Objects;

/**
 * 一条无法映射的客户端声明。刻意保留规则编号、字段名与原始形态：调用方据此生成拒绝记录，
 * 审查者据此复现，而不是只拿到一句「不支持」。
 *
 * @param rule 命中的规则编号
 * @param field 出问题的字段（一般与 {@link ClientRule#field()} 相同）
 * @param shape 出问题的源码 / JSON 形态，压缩空白后截断
 * @param reason 为什么该形态不在能力白名单内
 * @param sourceRef 来源引用，形如 {@code ExampleClient.java:12} 或 {@code assets/example/models/item/ruby.json}
 */
public record UnmappedClientDeclaration(
        ClientRule rule, String field, String shape, String reason, String sourceRef) {

    public UnmappedClientDeclaration {
        Objects.requireNonNull(rule, "unmapped.rule");
        requireText(field, "unmapped.field");
        requireText(shape, "unmapped.shape");
        requireText(reason, "unmapped.reason");
        requireText(sourceRef, "unmapped.sourceRef");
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
