package dev.unimute.inject;

import java.util.Set;

/**
 * {@code @Redirect}：替换目标方法里某一个调用、字段访问或对象构造。
 *
 * <p>v1 支持 {@code INVOKE / FIELD / NEW} 三个注入点，三者都必须给出 {@code target}；
 * {@code @Redirect} 的语义就是"换掉这个具体调用"，没有 target 就无从确定替换对象。
 * {@code slice}、{@code allow}、{@code constraints}、{@code id}
 * 不在骨架的解释范围内，出现即拒绝。{@code require}/{@code expect} 进计划：前者决定"匹配不够就失败"，
 * 后者是作者对匹配数的断言，两者都要按真实匹配数核对。{@code remap} 允许出现但不解释：宿主名按字面量解析，
 * refmap 重映射对计划无意义（与 {@code at.remap} 同一口径）。
 */
final class RedirectParser extends SelectorParser {

    private static final String DESCRIPTOR = "Lorg/spongepowered/asm/mixin/injection/Redirect;";

    RedirectParser() {
        super(
                DESCRIPTOR,
                InjectionKind.REDIRECT,
                Set.of("method", "at", "remap", "require", "expect", "allow", "slice"),
                Set.of(AtKind.INVOKE, AtKind.FIELD, AtKind.NEW));
    }
}
