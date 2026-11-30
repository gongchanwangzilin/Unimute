package dev.unimute.inject;

import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/**
 * {@code @Inject}：在目标方法的普通注入点插入一次回调。
 *
 * <p>支持 {@code HEAD / RETURN / TAIL / INVOKE / FIELD / NEW / CONSTANT} 七个注入点。{@code CONSTANT}
 * 是后加的：`InjectTransform.candidates` 早就按 {@code @At("CONSTANT")} 的判别式挑指令，而解析器白名单里
 * 没有它，于是能力在变换侧、拒绝在解析侧——「收下不判定」的反面：**做得到却不许写**。
 * {@code STORE}/{@code LOAD} 仍拒：变换器那一支还没实现，拒绝理由是 {@code AT_KIND_UNSUPPORTED}。{@code cancellable} 现在是真能力：读进计划，
 * 由 {@code InjectTransform} 生成 {@code CallbackInfo} 并以 {@code isCancelled()} 短路剩余原逻辑。
 * {@code require}/{@code expect}/{@code locals}/{@code id} 进白名单：它们是上游 {@code @Inject} 的合法元素，
 * 认不出来就判「未知元素」，等于把上游的宽容与断言判成模组的错（{@code require} 上游缺省 0，
 * 见 {@code InjectionEngine#apply(List, Targets, int)}）。{@code require}/{@code expect} 由
 * {@link SelectorParser} 读成计划字段，{@code locals} 影响捕获哪些局部变量、目前不解释（捕获面照旧只认目标形参），
 * {@code id} 只是注入器的名字、对字节码没有影响。
 *
 * <p>{@code allow} 现在也是真能力：它进计划字段，由
 * {@code InjectionEngine#countViolation} 与 {@code require} 成对核对（下界 / 上界），超过就带
 * {@code INJECTION_ALLOW_COUNT_EXCEEDED} 拒绝。{@code expect} 同理：写了 {@code require}/{@code allow}
 * 时以它们为准，否则它同时当上下界（javadoc 的「断言此处应当有几次匹配」）。此前这两个元素「收下但不参与
 * 判定」——注解上的断言被静默丢掉，比拒绝难查得多。
 *
 * <p>{@code constraints} 仍拒绝：约束表达式不参与判定，忽略它会放过作者要求拦下的形态。
 *
 * <p>缺省 {@code at} 按 Mixin 的语义取 {@code @At("HEAD")}：这不是猜测，而是注解自己声明的默认值。
 * {@code slice} 由 {@link SliceReader} 读成闭区间并在变换阶段真求值；读不懂就带码拒绝。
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
                Set.of("method", "at", "slice", "remap", "cancellable", "require", "expect", "allow", "id"),
                Set.of(AtKind.HEAD, AtKind.RETURN, AtKind.TAIL, AtKind.INVOKE, AtKind.FIELD, AtKind.NEW,
                        AtKind.CONSTANT));
    }

    @Override
    protected Optional<InjectionRejection> specialElementRefusal(ParseContext context, String name) {
        if (!"locals".equals(name)) {
            return Optional.empty();
        }
        return Optional.of(new InjectionRejection(InjectionRejectionCode.INJECT_LOCALS_UNSUPPORTED,
                context.mixinClass(), context.handlerMember(),
                "元素 locals 指名要捕获哪些局部变量，而我们的捕获面尚未实现（当前只认目标形参）；"
                        + "接受它会让 CAPTURE_FAILHARD/SOFT 被静默降级成 NO_CAPTURE——"
                        + "玩家少功能、日志干净，比带码拒绝更糟。与捕获实现同一批放开，不许分两批"));
    }

    @Override
    boolean cancellable(AnnotationElements annotation) {
        return annotation.flag("cancellable").orElse(false);
    }

    @Override
    Optional<InjectionPoint> defaultAt() {
        return Optional.of(new InjectionPoint(AtKind.HEAD, Optional.empty(), OptionalInt.empty()));
    }
}
