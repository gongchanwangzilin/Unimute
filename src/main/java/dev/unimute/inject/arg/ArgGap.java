package dev.unimute.inject.arg;

import java.util.Objects;

/**
 * 一条缺口：某条声明形态合法，但我们没有承载它，因此这条声明不注入。
 *
 * <p>与 {@link ArgRefusal} 并列而不是它的子类型：拒绝会让整类不承载（AGENTS.md 第 5 条），
 * 缺口只让这一条声明缺席。两者混成一个类型，消费方就只能读理由措辞来区分归因。
 *
 * @param code        缺口码
 * @param subject     Mixin 类（点分二进制名）
 * @param declaration 处理器成员 {@code name+descriptor}
 * @param targetClass 这条声明打的目标类；只在 {@code @Mixin} 的目标唯一时给，多目标时留空
 * @param reason      具体理由：点明形态、上游怎么处理、我们为什么承载不了
 */
public record ArgGap(
        ArgGapCode code, String subject, String declaration, String targetClass, String reason) {

    public ArgGap {
        Objects.requireNonNull(code, "argGap.code");
        subject = require(subject, "argGap.subject");
        declaration = require(declaration, "argGap.declaration");
        reason = require(reason, "argGap.reason");
        targetClass = targetClass == null ? "" : targetClass.trim();
    }

    /** 单行摘要，形如 {@code SELECTOR_SHAPE_UNIMPLEMENTED [a.b.Mixin] onTick()V: ...}。 */
    public String summary() {
        return code.name() + " [" + subject + "] " + declaration + ": " + reason;
    }

    private static String require(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空白");
        }
        return value;
    }
}
