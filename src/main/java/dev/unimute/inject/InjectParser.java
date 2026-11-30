package dev.unimute.inject;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/**
 * {@code @Inject}：在目标方法的普通注入点插入一次回调。
 *
 * <p>注入点种类：{@code HEAD / RETURN / TAIL / INVOKE / INVOKE_ASSIGN / INVOKE_STRING / JUMP} 与
 * 必须带 {@code target} 的 {@code FIELD / NEW} 都在词表内并各自有变换；{@code CONSTANT} 既由
 * {@code @ModifyConstant} 与其 {@code @Constant} 判别式承担，也接受 {@code @Inject} 上的
 * {@code @At("CONSTANT")}——{@code InjectTransform.candidates} 早就按判别式挑指令，解析器白名单里没有它时，
 * 能力在变换侧、拒绝在解析侧，那是「做得到却不许写」。词表之外的取值不猜成 {@code HEAD}，
 * 按 {@link InjectionRejectionCode#AT_KIND_UNKNOWN} 拒绝。{@code cancellable} 现在是真能力：读进计划，
 * 由 {@code InjectTransform} 生成 {@code CallbackInfo} 并以 {@code isCancelled()} 短路剩余原逻辑。
 * {@code require}/{@code expect}/{@code locals}/{@code id} 进白名单：它们是上游 {@code @Inject} 的合法元素，
 * 认不出来就判「未知元素」，等于把上游的宽容与断言判成模组的错（{@code require} 上游缺省 0，
 * 见 {@code InjectionEngine#apply(List, Targets, int)}）。{@code require}/{@code expect} 由
 * {@link SelectorParser} 读成计划字段；{@code locals} 是上游的 {@code LocalCapture} 枚举，读成
 * {@link LocalsCapture} 并真落地捕获（捕获面 = 落点处的整个局部变量帧，顺序见 {@link LocalsCapture}），
 * {@code id} 是注入器的名字，上游把它（连同 {@code @At.id}）拼成 {@code CallbackInfo} 的 name，
 * 模组用 {@code CallbackInfo#getId()} 读回来（{@code CallbackInjector.java:736-740}）。
 * 我们目前一律把目标成员名当 name 传进去：这是<b>已知能力缺口</b>，不是「对字节码没有影响」。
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
                Set.of("method", "at", "slice", "remap", "cancellable", "require", "expect", "allow", "locals",
                        "id"),
                Set.of(AtKind.HEAD, AtKind.RETURN, AtKind.TAIL, AtKind.INVOKE, AtKind.INVOKE_ASSIGN,
                        AtKind.INVOKE_STRING, AtKind.JUMP, AtKind.FIELD, AtKind.NEW, AtKind.CONSTANT));
    }

    /**
     * {@code locals} 是 {@code LocalCapture} 枚举（{@code Inject.java:209}），不是变量名列表；
     * 读到的常量名逐项映射，认不出来的常量带码拒绝，不猜成「没写」。
     */
    @Override
    LocalsCapture localsOf(ParseContext context, AnnotationElements annotation,
            List<InjectionRejection> rejections) {
        Optional<String> constant = annotation.atom("locals");
        if (constant.isEmpty()) {
            return LocalsCapture.NO_CAPTURE;
        }
        Optional<LocalsCapture> mode = LocalsCapture.of(constant.get());
        if (mode.isEmpty()) {
            rejections.add(elementRefusal(context, InjectionRejectionCode.ELEMENT_UNSUPPORTED,
                    "locals=\"" + constant.get() + "\" 不是 LocalCapture 的取值（上游只有 "
                            + LocalsCapture.names() + "）：这个元素是枚举，不是变量名列表。"
                            + "按「不捕获」继续会让处理器的形参整组收不到值，所以这里明确拒绝"));
        }
        return mode.orElse(LocalsCapture.NO_CAPTURE);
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
