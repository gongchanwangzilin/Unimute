package dev.unimute.inject;

import java.util.Objects;

/**
 * 一条「形态合法、我们没承载」的注入声明缺口：这条声明不注入，同一类的其余声明照常加载。
 *
 * <p>与 {@link InjectionRejection} 并列而不是它的子类型：拒绝会让整类不成立（CLS-006），缺口只让这一条
 * 缺席，归因也落在我们这边（AGENTS.md「缺口是债，不是通过」）。两者混成一个类型，消费方就只能靠理由措辞
 * 区分归因。
 *
 * <p>{@code code} 直接取 {@link LedgerCodes} 的常量：缺口最终要落成台账的一行，而台账码是那张表唯一的
 * 登记处；在这里另起一套码，报表按码聚合时就会多出一栏没人登记的名字。
 *
 * @param code          台账码（{@link LedgerCodes} 的常量）
 * @param mixinClass    声明这条注入的 Mixin 类（点分二进制名）
 * @param handlerMember 处理器成员 {@code name+descriptor}
 * @param targetClass   {@code @Mixin} 目标类（点分二进制名）；说不清是哪个目标时为空串
 * @param selector      制品里写的那份选择器原文，逐字
 * @param reason        具体理由：点明形态、上游怎么处理、我们为什么承载不了
 */
record SelectorGap(
        String code,
        String mixinClass,
        String handlerMember,
        String targetClass,
        String selector,
        String reason) {

    SelectorGap {
        Objects.requireNonNull(code, "selectorGap.code");
        Objects.requireNonNull(mixinClass, "selectorGap.mixinClass");
        Objects.requireNonNull(handlerMember, "selectorGap.handlerMember");
        Objects.requireNonNull(targetClass, "selectorGap.targetClass");
        Objects.requireNonNull(selector, "selectorGap.selector");
        Objects.requireNonNull(reason, "selectorGap.reason");
    }

    /** 单行摘要，形如 {@code CODE [a.b.Mixin] onTick()V "tick": ...}。 */
    String summary() {
        return code + " [" + mixinClass + "] " + handlerMember + " \"" + selector + "\": " + reason;
    }
}
