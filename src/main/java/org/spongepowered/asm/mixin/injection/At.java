package org.spongepowered.asm.mixin.injection;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 机械移植自 Mixin 0.8.5（1.20.1 世代）的 {@code org.spongepowered.asm.mixin.injection.At}：
 * 成员名、默认值、嵌套 {@code Shift} 枚举与 {@code @Retention}/{@code @Target} 与上游逐字一致。
 *
 * <p>声明面完整、语义不在这里：{@code value}/{@code slice}/{@code shift}/{@code by}/{@code args}/
 * {@code target}/{@code desc}/{@code ordinal}/{@code opcode}/{@code remap} 都只是声明，
 * 读取与判定属注入层（{@code dev.unimute.inject/**}）。注入层当前不认的成员必须产出缺口行，
 * 不许在本类里假装生效。
 *
 * <p>保留期照上游是 {@code RUNTIME}：模组会反射读 {@code @At}，写成 {@code CLASS} 会让那一路看不见。
 */
@Target({ /* No targets allowed */ })
@Retention(RetentionPolicy.RUNTIME)
public @interface At {

    /** 上游 {@code At.Shift}：注入点相对偏移模式。 */
    enum Shift {

        NONE,

        BEFORE,

        AFTER,

        BY
    }

    public String id() default "";

    public String value();

    public String slice() default "";

    public Shift shift() default Shift.NONE;

    public int by() default 0;

    public String[] args() default { };

    public String target() default "";

    public Desc desc() default @Desc("");

    public int ordinal() default -1;

    public int opcode() default -1;

    public boolean remap() default true;
}
