package dev.unimute.inject;

import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/**
 * {@code @Inject}：在目标方法的普通注入点插入一次回调。
 *
 * <p>v1 支持 {@code HEAD / RETURN / TAIL / INVOKE} 四个注入点；{@code JUMP}、{@code CONSTANT}、
 * {@code INVOKE_ASSIGN} 等会改变"在哪条指令上命中"的种类不在词表内，按
 * {@link InjectionRejectionCode#AT_KIND_UNSUPPORTED} 拒绝。{@code cancellable}、{@code require}、
 * {@code locals}、{@code constraints}、{@code id} 会让注入结果与模组意图不同，骨架不解释它们，
 * 出现即拒绝；计划里也没有对应字段可以承载。
 *
 * <p>缺省 {@code at} 按 Mixin 的语义取 {@code @At("HEAD")}：这不是猜测，而是注解自己声明的默认值。
 * {@code slice} 仍然拒绝——它把搜索范围收窄到一段指令，本通道的计划与变换还没有承载区间，
 * 静默按全方法求值会落到别的指令上。
 *
 * <p>{@code remap} 允许出现但不解释：宿主名按字面量解析，refmap 重映射对计划无意义
 * （与 {@code at.remap} 同一口径）。
 */
final class InjectParser extends SelectorParser {

    private static final String DESCRIPTOR = "Lorg/spongepowered/asm/mixin/injection/Inject;";

    InjectParser() {
        super(
                DESCRIPTOR,
                InjectionKind.INJECT,
                Set.of("method", "at", "remap"),
                Set.of(AtKind.HEAD, AtKind.RETURN, AtKind.TAIL, AtKind.INVOKE));
    }

    @Override
    Optional<InjectionPoint> defaultAt() {
        return Optional.of(new InjectionPoint(AtKind.HEAD, Optional.empty(), OptionalInt.empty()));
    }
}
