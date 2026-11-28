package dev.unimute.inject;


/**
 * 计划项的溯源：它来自哪个 Mixin 类、哪个处理器方法与哪个注解。
 *
 * @param mixinClass 声明该注解的 Mixin 类（点分二进制名，取自字节码而不是调用方声称）
 * @param annotation 注解简单名，带 {@code @} 前缀
 * @param handler    处理器方法，{@code name+descriptor}
 */
public record SourceRef(String mixinClass, String annotation, String handler) {

    public SourceRef {
        mixinClass = Texts.require(mixinClass, "sourceRef.mixinClass");
        annotation = Texts.require(annotation, "sourceRef.annotation");
        handler = Texts.require(handler, "sourceRef.handler");
    }

    /** 定位指针，形如 {@code onTick()V@Inject}。 */
    public String pointer() {
        return handler + "@" + annotation;
    }
}
