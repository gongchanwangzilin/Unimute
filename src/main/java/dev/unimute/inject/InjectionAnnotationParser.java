package dev.unimute.inject;

/**
 * 一类注入注解的解析器。骨架里每个注解恰好一个实现，且都必须显式声明：
 *
 * <ul>
 *   <li>{@link #descriptor()} —— 它认哪个注解（{@code @Inject}、{@code @Redirect}、{@code @Overwrite}、
 *       {@code @ModifyArg}、{@code @ModifyVariable}、{@code @Accessor}）；</li>
 *   <li>{@link #kind()} —— 产出的计划记什么种类；</li>
 *   <li>{@link #parse} —— 把注解元素翻成计划，翻不了的部分成为 {@link InjectionRejection}。</li>
 * </ul>
 *
 * <p>没有"默认实现"：不认识的注解不会被某个通配解析器收下并当成已支持，而是由上层记成
 * {@link InjectionRejectionCode#UNMAPPED_ANNOTATION}。
 */
interface InjectionAnnotationParser {

    /** 注解描述符，形如 {@code Lorg/spongepowered/asm/mixin/injection/Inject;}。 */
    String descriptor();

    /** 这个注解对应的注入种类。 */
    InjectionKind kind();

    /** 解析一次注解；失败必须落成拒绝记录，不得抛未捕获异常。 */
    AnnotationParse parse(ParseContext context, AnnotationElements elements);

    /** 注解简单名，例如 {@code Inject}，用于溯源与拒绝理由。 */
    default String annotationName() {
        String payload = descriptor().substring(1, descriptor().length() - 1);
        return payload.substring(payload.lastIndexOf('/') + 1);
    }
}
