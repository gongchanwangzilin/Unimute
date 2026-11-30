package dev.unimute.inject;

import java.util.Optional;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 一条<b>常量指令</b>在 JVM 意义上的值。
 *
 * <p>常量指令的判定按上游 {@code Bytecode.isConstant}：{@code ICONST_M1..ICONST_5}、{@code LCONST_0/1}、
 * {@code FCONST_0/1/2}、{@code DCONST_0/1}、{@code ACONST_NULL}、{@code BIPUSH}/{@code SIPUSH}、
 * {@code LDC}。取值范围不按"操作码看起来像"猜：{@code INSTANCEOF} 一类带 {@code Type} 操作数但不是常量的
 * 指令不在此列。
 *
 * <p>为什么把取值单独建模：{@code @At("CONSTANT")} 与 {@code @ModifyConstant} 是<b>两套判据</b>
 * （前者「落在常量指令上」，后者「按值/类型挑选常量并改写」），但两者对"这条指令的常量值是什么"的
 * 读取必须只有一份实现——两份读取口径迟早会在 {@code nullValue}、{@code classValue} 这些边角上分叉。
 *
 * @param kind  常量种类，与 {@link ConstantMatch.Kind} 同一套（不含 {@link ConstantMatch.Kind#BY_TYPE}）
 * @param value 值：{@code Integer}/{@code Long}/{@code Float}/{@code Double}/{@code String}；
 *              {@link ConstantMatch.Kind#CLASS} 时是类的内部名；{@link ConstantMatch.Kind#NULL} 时为空
 */
public record ConstantValue(ConstantMatch.Kind kind, Optional<Object> value) {

    public ConstantValue {
        if (kind == ConstantMatch.Kind.BY_TYPE) {
            throw new IllegalArgumentException("常量指令没有「按类型匹配」这一种取值形态");
        }
    }

    /**
     * 从 ASM 回调拿到的原始材料还原常量值。
     *
     * @param opcode   指令操作码
     * @param ldcValue {@code LDC} 的常量池载荷；其他指令传 {@code null}
     * @param operand  {@code BIPUSH}/{@code SIPUSH} 的操作数；其他指令传 0
     * @return 不是常量指令时为空
     */
    public static Optional<ConstantValue> of(int opcode, Object ldcValue, int operand) {
        Optional<ConstantValue> immediate = immediate(opcode);
        if (immediate.isPresent()) {
            return immediate;
        }
        if (opcode == Opcodes.BIPUSH || opcode == Opcodes.SIPUSH) {
            return Optional.of(integer(operand));
        }
        if (opcode == Opcodes.LDC) {
            return pooled(ldcValue);
        }
        return Optional.empty();
    }

    /** 不带操作数的常量指令（{@code ICONST_*}/{@code LCONST_*}/{@code FCONST_*}/{@code DCONST_*}/{@code ACONST_NULL}）。 */
    private static Optional<ConstantValue> immediate(int opcode) {
        if (opcode >= Opcodes.ICONST_M1 && opcode <= Opcodes.ICONST_5) {
            return Optional.of(integer(opcode - Opcodes.ICONST_0));
        }
        if (opcode == Opcodes.LCONST_0 || opcode == Opcodes.LCONST_1) {
            return Optional.of(new ConstantValue(ConstantMatch.Kind.LONG,
                    Optional.of((long) (opcode - Opcodes.LCONST_0))));
        }
        if (opcode >= Opcodes.FCONST_0 && opcode <= Opcodes.FCONST_2) {
            return Optional.of(new ConstantValue(ConstantMatch.Kind.FLOAT,
                    Optional.of((float) (opcode - Opcodes.FCONST_0))));
        }
        if (opcode == Opcodes.DCONST_0 || opcode == Opcodes.DCONST_1) {
            return Optional.of(new ConstantValue(ConstantMatch.Kind.DOUBLE,
                    Optional.of((double) (opcode - Opcodes.DCONST_0))));
        }
        if (opcode == Opcodes.ACONST_NULL) {
            return Optional.of(new ConstantValue(ConstantMatch.Kind.NULL, Optional.empty()));
        }
        return Optional.empty();
    }

    /** {@code LDC} 的常量池载荷：只有基本类型常量、字符串与类字面量算常量。 */
    private static Optional<ConstantValue> pooled(Object payload) {
        if (payload instanceof Integer number) {
            return Optional.of(integer(number));
        }
        if (payload instanceof Long number) {
            return Optional.of(new ConstantValue(ConstantMatch.Kind.LONG, Optional.of(number)));
        }
        if (payload instanceof Float number) {
            return Optional.of(new ConstantValue(ConstantMatch.Kind.FLOAT, Optional.of(number)));
        }
        if (payload instanceof Double number) {
            return Optional.of(new ConstantValue(ConstantMatch.Kind.DOUBLE, Optional.of(number)));
        }
        if (payload instanceof String text) {
            return Optional.of(new ConstantValue(ConstantMatch.Kind.STRING, Optional.of(text)));
        }
        if (payload instanceof Type type && (type.getSort() == Type.OBJECT || type.getSort() == Type.ARRAY)) {
            // 类字面量：上游 classValue 收到的是 Type，比较的是同一个 Type；这里统一成内部名，
            // 让两个制品里的两种写法（点分 / 内部名）在比较时落到同一个键上。
            return Optional.of(new ConstantValue(ConstantMatch.Kind.CLASS, Optional.of(type.getInternalName())));
        }
        return Optional.empty();
    }

    private static ConstantValue integer(int value) {
        return new ConstantValue(ConstantMatch.Kind.INT, Optional.of(value));
    }

    /** 确定性文本，用于台账、拒绝理由与测试断言。 */
    public String describe() {
        return kind + value.map(found -> "=" + found).orElse("");
    }
}
