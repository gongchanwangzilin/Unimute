package org.spongepowered.asm.mixin;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 上游 {@code @Mixin} 的最小垫片（Mixin 0.8.x 语义）：把渲染类/处理器声明成「要插进哪个目标类」。
 *
 * <p>只要引擎在字节码层面读得到这两个元素即可，不参与运行期逻辑。已实现：{@link #value()}、
 * {@link #targets()}。未实现：{@code remap}、{@code priority}、{@code pseudo} 等——本仓的解析器
 * （{@code dev.unimute.inject.MixinScanner}）只认前两个，多出来的元素不读也不假装读。
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface Mixin {

    /** 目标类的类字面量（{@code @Mixin(TitleScreen.class)}）；本仓不用这一支，只读 {@link #targets()}。 */
    Class<?>[] value() default {};

    /** 目标类的点分名（{@code "net.minecraft.class_442"}）。 */
    String[] targets() default {};
}
