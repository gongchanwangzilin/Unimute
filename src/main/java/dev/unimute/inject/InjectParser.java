package dev.unimute.inject;

import java.util.Set;

/**
 * {@code @Inject}：在目标方法的普通注入点插入一次回调。
 *
 * <p>v1 支持 {@code HEAD / RETURN / TAIL / INVOKE} 四个注入点；{@code JUMP}、{@code CONSTANT}、
 * {@code INVOKE_ASSIGN} 等会改变"在哪条指令上命中"的种类不在词表内，按
 * {@link InjectionRejectionCode#AT_KIND_UNSUPPORTED} 拒绝。{@code cancellable}、{@code require}、
 * {@code locals}、{@code slice}、{@code constraints}、{@code id} 六个元素会让注入结果与模组意图不同，
 * 骨架不解释它们，出现即拒绝；计划里也没有对应字段可以承载。
 */
final class InjectParser extends SelectorParser {

    private static final String DESCRIPTOR = "Lorg/spongepowered/asm/mixin/injection/Inject;";

    InjectParser() {
        super(
                DESCRIPTOR,
                InjectionKind.INJECT,
                Set.of("method", "at"),
                Set.of(AtKind.HEAD, AtKind.RETURN, AtKind.TAIL, AtKind.INVOKE));
    }
}
