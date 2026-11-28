package dev.unimute.inject;

import java.util.Set;

/**
 * {@code @ModifyArg}：改写目标方法里某个调用的一个实参。
 *
 * <p>v1 只支持 {@code at = INVOKE}（这是 {@code @ModifyArg} 唯一有意义的注入点），并且**必须给出 target**。
 * {@code index}（被改写的第几个实参）、{@code slice}、{@code require}、{@code expect}、{@code allow}
 * 等元素一律拒绝：计划里没有"第几个实参"这一维，忽略 {@code index} 会把改写落到别的实参上。
 */
final class ModifyArgParser extends SelectorParser {

    private static final String DESCRIPTOR = "Lorg/spongepowered/asm/mixin/injection/ModifyArg;";

    ModifyArgParser() {
        super(
                DESCRIPTOR,
                InjectionKind.MODIFY_ARG,
                Set.of("method", "at"),
                Set.of(AtKind.INVOKE));
    }
}
