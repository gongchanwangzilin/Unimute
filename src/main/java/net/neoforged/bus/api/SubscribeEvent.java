package net.neoforged.bus.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 事件监听注解（对标 NeoForge 1.20.1 的 {@code net.neoforged.bus.api.SubscribeEvent}）。
 *
 * <p>默认值与上游一致，保留到运行期供扫描器读。
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface SubscribeEvent {

    /** 投递顺序权重。 */
    EventPriority priority() default EventPriority.NORMAL;

    /** 事件已被取消时是否仍投递。 */
    boolean receiveCanceled() default false;
}
