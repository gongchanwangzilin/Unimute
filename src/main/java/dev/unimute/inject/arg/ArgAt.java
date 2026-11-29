package dev.unimute.inject.arg;

import dev.unimute.inject.AtKind;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * 一个 {@code @At}：注入点种类、它盯住的成员、同种匹配的第几个，以及平移方式。
 *
 * <p>四个维度分开存而不是压成一段字符串：{@code ordinal} 缺省与显式 {@code ordinal=0} 是两种不同的声明，
 * {@code shift=NONE} 与缺省也不同——合并成文本就再也分不开。
 *
 * <p>{@code @At.value} 允许带说明符后缀（{@code INVOKE:LAST}）。查询上的说明符决定多条匹配取哪一条
 * （缺省 {@link Specifier#ALL}，即全部）；slice 端点上的说明符缺省是 {@link Specifier#FIRST}，
 * 且不接受 {@link Specifier#ALL}——端点必须收敛到一条指令。
 *
 * <p>{@code shift=BY} 不在本骨架内：按 N 条指令平移会让注入点越过不确定数量的指令，
 * 由 {@link ArgRefusalCode#AT_SHIFT_BY_UNSUPPORTED} 拒绝，而不是只取第一条。
 *
 * @param kind      注入点种类
 * @param target    成员目标；{@code HEAD/RETURN/TAIL/STORE/LOAD} 为空
 * @param ordinal   同种匹配的序号，未声明时为空（查询=全部匹配，端点=说明符决定）
 * @param shift     平移方式
 * @param specifier {@code @At.value} 的说明符后缀，未声明时为 {@link Specifier#DEFAULT}
 * @param constant  {@code @At("CONSTANT")} 的 {@code args} 判别式，只有这一种注入点有
 */
public record ArgAt(AtKind kind, Optional<MemberRef> target, OptionalInt ordinal, Shift shift, Specifier specifier,
        Optional<dev.unimute.inject.ConstantArgs> constant) {

    public ArgAt {
        Objects.requireNonNull(kind, "argAt.kind");
        Objects.requireNonNull(target, "argAt.target");
        Objects.requireNonNull(ordinal, "argAt.ordinal");
        Objects.requireNonNull(shift, "argAt.shift");
        Objects.requireNonNull(specifier, "argAt.specifier");
        Objects.requireNonNull(constant, "argAt.constant");
        if (constant.isPresent() && kind != AtKind.CONSTANT) {
            throw new IllegalArgumentException("注入点 " + kind + " 不接受常量判别式");
        }
    }

    /** 便捷构造：没有常量判别式。 */
    public ArgAt(AtKind kind, Optional<MemberRef> target, OptionalInt ordinal, Shift shift, Specifier specifier) {
        this(kind, target, ordinal, shift, specifier, Optional.empty());
    }

    /** 确定性文本，用于计划描述与测试断言。 */
    public String describe() {
        StringBuilder text = new StringBuilder(kind.name());
        target.ifPresent(value -> text.append(' ').append(value.describe()));
        if (ordinal.isPresent()) {
            text.append(" ordinal=").append(ordinal.getAsInt());
        }
        if (shift != Shift.NONE) {
            text.append(" shift=").append(shift.name());
        }
        if (specifier != Specifier.DEFAULT) {
            text.append(" specifier=").append(specifier.name());
        }
        constant.ifPresent(value -> text.append(" constant=").append(value.describe()));
        return text.toString();
    }

    /** {@code @At.shift} 词表；{@code BY} 由读取器直接拒绝。 */
    public enum Shift {
        NONE,
        BEFORE,
        AFTER
    }

    /** {@code @At.value} 的说明符后缀。 */
    public enum Specifier {
        DEFAULT,
        ALL,
        FIRST,
        LAST,
        ONE
    }
}
