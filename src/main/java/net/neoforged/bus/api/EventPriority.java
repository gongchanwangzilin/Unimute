package net.neoforged.bus.api;

/**
 * 事件优先级（对标 NeoForge 1.20.1 的 {@code net.neoforged.bus.api.EventPriority}）。
 *
 * <p>已实现：五个常量，名字与声明顺序与上游一致。未实现成员：无。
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
