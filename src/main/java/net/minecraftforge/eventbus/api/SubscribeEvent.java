package net.minecraftforge.eventbus.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 事件监听注解（对标 Forge 1.20.1 的 {@code net.minecraftforge.eventbus.api.SubscribeEvent}）。
 *
 * <p>两个元素的默认值与上游一致，保留到运行期：我们的扫描器读注解，不按方法名猜。
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface SubscribeEvent {

    /** 投递顺序权重。 */
    EventPriority priority() default EventPriority.NORMAL;

    /** 事件已被取消时是否仍投递。 */
    boolean receiveCanceled() default false;
}
