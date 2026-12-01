package org.spongepowered.asm.mixin.injection.modify;

import org.spongepowered.asm.mixin.injection.throwables.InvalidInjectionException;

/**
 * 机械移植自 Mixin 0.8.5 的
 * {@code org.spongepowered.asm.mixin.injection.modify.InvalidImplicitDiscriminatorException}：
 * {@code @ModifyVariable} 没法从方法体推断出该改哪个局部变量时抛它（上游要求模组显式写 {@code ordinal}）。
 *
 * <p>语义即「更具体的 InvalidInjectionException」，没有未实现成员。
 */
public class InvalidImplicitDiscriminatorException extends InvalidInjectionException {

    private static final long serialVersionUID = 1L;

    public InvalidImplicitDiscriminatorException(String message) {
        super((org.spongepowered.asm.mixin.injection.selectors.ISelectorContext) null, message);
    }
}
