package dev.unimute.inject;

import java.util.Set;

/**
 * {@code @Redirect}：替换目标方法里某一个调用、字段访问或对象构造。
 *
 * <p>v1 支持 {@code INVOKE / FIELD / NEW} 三个注入点，三者都必须给出 {@code target}；
 * {@code @Redirect} 的语义就是"换掉这个具体调用"，没有 target 就无从确定替换对象。
 * {@code slice}、{@code require}、{@code expect}、{@code allow}、{@code constraints}、{@code id}
 * 不在骨架的解释范围内，出现即拒绝。
 */
final class RedirectParser extends SelectorParser {

    private static final String DESCRIPTOR = "Lorg/spongepowered/asm/mixin/injection/Redirect;";

    RedirectParser() {
        super(
                DESCRIPTOR,
                InjectionKind.REDIRECT,
                Set.of("method", "at"),
                Set.of(AtKind.INVOKE, AtKind.FIELD, AtKind.NEW));
    }
}
