package org.spongepowered.asm.mixin.injection;

import java.lang.annotation.ElementType;
import java.lang.annotation.Target;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.injection.Coerce}：
 * 打在注入处理器的形参上，表示「这个参数按目标方法的实际类型强制转换，不要在 remap 阶段改名」。
 *
 * <p>上游是空注解、只允许出现在形参位置；这里逐字一致（成员集合为空即全部语义）。
 */
@Target(ElementType.PARAMETER)
public @interface Coerce {
}
