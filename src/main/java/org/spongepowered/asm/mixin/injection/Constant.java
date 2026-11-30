package org.spongepowered.asm.mixin.injection;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.objectweb.asm.Opcodes;

/**
 * 机械移植自 Mixin 0.8.5（1.20.1 世代）的 {@code org.spongepowered.asm.mixin.injection.Constant}：
 * {@code @ModifyConstant} 的注入点声明。成员名、默认值、{@link Condition} 嵌套枚举与
 * {@code @Target}/{@code @Retention} 与上游逐字一致。
 *
 * <p>枚举 {@link Condition} 的两个方法 {@code getEquivalentCondition()} / {@code getOpcodes()} 与上游同名同义，
 * 因为上游把它们当数据用（{@code expandZeroConditions} 的等价条件与字节码操作数）。
 */
@Target({ /* No targets allowed */ })
@Retention(RetentionPolicy.RUNTIME)
public @interface Constant {

    /** 上游 {@code Constant.Condition}：零值比较的展开条件。 */
    enum Condition {

        LESS_THAN_ZERO(Opcodes.IFLT, Opcodes.IFGE),

        LESS_THAN_OR_EQUAL_TO_ZERO(Opcodes.IFLE, Opcodes.IFGT),

        GREATER_THAN_OR_EQUAL_TO_ZERO(Condition.LESS_THAN_ZERO),

        GREATER_THAN_ZERO(Condition.LESS_THAN_OR_EQUAL_TO_ZERO);

        private final int[] opcodes;

        private final Condition equivalence;

        Condition(int... opcodes) {
            this(null, opcodes);
        }

        Condition(Condition equivalence) {
            this(equivalence, equivalence.opcodes);
        }

        Condition(Condition equivalence, int... opcodes) {
            this.equivalence = equivalence != null ? equivalence : this;
            this.opcodes = opcodes;
        }

        public Condition getEquivalentCondition() {
            return this.equivalence;
        }

        public int[] getOpcodes() {
            return this.opcodes;
        }
    }

    public boolean nullValue() default false;

    public int intValue() default 0;

    public float floatValue() default 0.0F;

    public long longValue() default 0L;

    public double doubleValue() default 0.0;

    public String stringValue() default "";

    public Class<?> classValue() default Object.class;

    public int ordinal() default -1;

    public String slice() default "";

    public Condition[] expandZeroConditions() default {};

    public boolean log() default false;
}
