package net.minecraftforge.eventbus.api;

/**
 * 事件优先级（对标 Forge 1.20.1 的 {@code net.minecraftforge.eventbus.api.EventPriority}）。
 *
 * <p>常量名字与声明顺序与上游一致：模组写 {@code @SubscribeEvent(priority = EventPriority.HIGH)}，
 * 也有按 {@code ordinal()} 比较的写法。
 *
 * <p>已实现：五个常量。未实现成员：无。
 */
public enum EventPriority {
    /** 最先。 */
    HIGHEST,
    /** 次先。 */
    HIGH,
    /** 默认。 */
    NORMAL,
    /** 次后。 */
    LOW,
    /** 最后。 */
    LOWEST
}
