package dev.unimute.inject;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * 一个注入点：{@code at} 的种类、它盯住的调用/字段目标（如果需要）、同种匹配的第几个，以及
 * {@code shift}/{@code by} 与 {@code opcode} 两个会改变"落在哪条指令上"的元素。
 *
 * <p>取值分开存而不是压成一段字符串：{@code ordinal} 缺省（{@link OptionalInt#empty()}）与显式
 * {@code ordinal = 0} 是两种不同的声明，合并成文本就再也分不开；{@code shift} 同理——没写 shift
 * 与写了 {@code shift = NONE} 是同一件事，但与 {@code shift = AFTER} 差一条指令。
 *
 * @param kind       {@code @At} 的注入点种类
 * @param target     {@code @At.target}，形如 {@code Lnet/minecraft/client/MinecraftClient;tick()V}；无目标的种类为空
 * @param ordinal    {@code @At.ordinal}，未声明时为空
 * @param shift      {@code @At.shift}，未声明时为空
 * @param shiftAmount {@code @At.by}，未声明时为空（{@code BEFORE}/{@code AFTER} 缺省 1）
 * @param opcode     {@code @At.opcode}，未声明时为空：只匹配这个操作码的指令
 * @param constant   {@code @At("CONSTANT")} 的 {@code args} 判别式；{@code INVOKE_STRING} 借用这一格
 *                   装 {@code args.ldc} 那个字符串（上游 {@code BeforeStringInvoke} 的命名参数）
 */
public record InjectionPoint(
        AtKind kind,
        Optional<String> target,
        OptionalInt ordinal,
        Optional<AtShift> shift,
        OptionalInt shiftAmount,
        OptionalInt opcode,
        Optional<ConstantArgs> constant) {

    public InjectionPoint {
        Objects.requireNonNull(kind, "injectionPoint.kind");
        Objects.requireNonNull(target, "injectionPoint.target");
        Objects.requireNonNull(ordinal, "injectionPoint.ordinal");
        Objects.requireNonNull(shift, "injectionPoint.shift");
        Objects.requireNonNull(shiftAmount, "injectionPoint.shiftAmount");
        Objects.requireNonNull(opcode, "injectionPoint.opcode");
        Objects.requireNonNull(constant, "injectionPoint.constant");
        if (constant.isPresent() && kind != AtKind.CONSTANT && kind != AtKind.INVOKE_STRING) {
            throw new IllegalArgumentException("注入点 " + kind + " 不接受常量判别式 " + constant.get().describe());
        }
        if (AtKind.TARGET_BEARING.contains(kind) && target.isEmpty()) {
            throw new IllegalArgumentException("注入点 " + kind + " 必须给出 target");
        }
        if (!AtKind.TARGET_BEARING.contains(kind) && target.isPresent()) {
            throw new IllegalArgumentException("注入点 " + kind + " 不接受 target: " + target.get());
        }
        if (shift.isEmpty() && shiftAmount.isPresent()) {
            throw new IllegalArgumentException("注入点 " + kind + " 写了 by 却没写 shift：步长无宿主");
        }
    }

    /** 旧调用点的便捷构造：没有 shift/opcode/常量判别式。 */
    public InjectionPoint(AtKind kind, Optional<String> target, OptionalInt ordinal) {
        this(kind, target, ordinal, Optional.empty(), OptionalInt.empty(), OptionalInt.empty(), Optional.empty());
    }

    /** 位移条数：正值向后、负值向前；没写 shift 时为 0。 */
    public int shiftDelta() {
        return shift.map(value -> value.delta(shiftAmount.orElse(1))).orElse(0);
    }

    /** 确定性文本，用于排序键、拒绝理由与测试断言。 */
    public String describe() {
        StringBuilder text = new StringBuilder(kind.name());
        target.ifPresent(value -> text.append(' ').append(value));
        if (ordinal.isPresent()) {
            text.append(" ordinal=").append(ordinal.getAsInt());
        }
        shift.ifPresent(value -> text.append(" shift=").append(value.name())
                .append(" by ").append(shiftAmount.orElse(1)));
        if (opcode.isPresent()) {
            text.append(" opcode=").append(OpcodeNames.of(opcode.getAsInt()));
        }
        constant.ifPresent(value -> text.append(" constant=").append(value.describe()));
        return text.toString();
    }
}
