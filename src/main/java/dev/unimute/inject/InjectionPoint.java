package dev.unimute.inject;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * 一个注入点：{@code at} 的种类、它盯住的调用/字段目标（如果需要），以及同种匹配的第几个。
 *
 * <p>三个取值分开存而不是压成一段字符串：{@code ordinal} 缺省（{@link OptionalInt#empty()}）与显式
 * {@code ordinal = 0} 是两种不同的声明，合并成文本就再也分不开。
 *
 * @param kind    {@code @At} 的注入点种类
 * @param target  {@code @At.target}，形如 {@code Lnet/minecraft/client/MinecraftClient;tick()V}；无目标的种类为空
 * @param ordinal {@code @At.ordinal}，未声明时为空
 */
public record InjectionPoint(AtKind kind, Optional<String> target, OptionalInt ordinal) {

    public InjectionPoint {
        Objects.requireNonNull(kind, "injectionPoint.kind");
        Objects.requireNonNull(target, "injectionPoint.target");
        Objects.requireNonNull(ordinal, "injectionPoint.ordinal");
        if (AtKind.TARGET_BEARING.contains(kind) && target.isEmpty()) {
            throw new IllegalArgumentException("注入点 " + kind + " 必须给出 target");
        }
        if (!AtKind.TARGET_BEARING.contains(kind) && target.isPresent()) {
            throw new IllegalArgumentException("注入点 " + kind + " 不接受 target: " + target.get());
        }
    }

    /** 确定性文本，用于排序键、拒绝理由与测试断言。 */
    public String describe() {
        StringBuilder text = new StringBuilder(kind.name());
        target.ifPresent(value -> text.append(' ').append(value));
        if (ordinal.isPresent()) {
            text.append(" ordinal=").append(ordinal.getAsInt());
        }
        return text.toString();
    }
}
