package dev.unimute.inject;

import java.util.Objects;

/**
 * 一条未映射 / 拒绝：带拒绝码、定位与具体理由，调用方拿到的永远不是一句笼统的"不支持"。
 *
 * <p>本类型不抛异常：解析失败的正常归宿是成为结果里的一条记录（AGENTS.md 第 2 条：
 * 不允许隐藏错误；失败也必须是可被消费的一等结果）。
 *
 * @param code        拒绝码
 * @param mixinClass  出问题的 Mixin 类（点分二进制名；字节码不可解析时为 {@code <unreadable>}）
 * @param declaration 定位：方法成员 {@code name+descriptor}、字段名或 {@code <class>}
 * @param reason      具体理由，含被拒绝的原始字面量
 */
public record InjectionRejection(
        InjectionRejectionCode code, String mixinClass, String declaration, String reason, String targetClass) {

    /** 目标类未知时的拒绝（选择器、注入点等）：目标类一栏留空，由上层按 Mixin 的 {@code @Mixin} 补齐。 */
    public InjectionRejection(
            InjectionRejectionCode code, String mixinClass, String declaration, String reason) {
        this(code, mixinClass, declaration, reason, "");
    }

    public InjectionRejection {
        Objects.requireNonNull(code, "injectionRejection.code");
        mixinClass = Texts.require(mixinClass, "injectionRejection.mixinClass");
        declaration = Texts.require(declaration, "injectionRejection.declaration");
        reason = Texts.require(reason, "injectionRejection.reason");
        targetClass = targetClass == null ? "" : targetClass;
    }

    /** 单行摘要，形如 {@code SELECTOR_WITHOUT_DESCRIPTOR [a.b.Mixin] onTick()V: ...}。 */
    public String summary() {
        return code.name() + " [" + mixinClass + "] " + declaration + ": " + reason;
    }
}
