package net.minecraftforge.eventbus.api;

/**
 * 事件优先级（上游 eventbus 6.2.33 的 {@code net.minecraftforge.eventbus.api.EventPriority}）。
 *
 * <p>常量名字与声明顺序与上游一致：{@code HIGHEST, HIGH, NORMAL, LOW, LOWEST, MONITOR}，
 * 并且上游声明了 {@code implements IEventListener}——所以 {@code EventPriority} 本身就是一个监听器句柄，
 * 它的 {@link #invoke(Event)} 干的事是把事件推进到这个阶段。
 *
 * <p><b>MONITOR 是 Forge 模组里最常见的优先级</b>（「我只观察、不改事件」的监听器几乎都写它），
 * 排在 {@code LOWEST} 之后：缺它不是「少一个常量」，是链接期 {@code NoSuchFieldError}。
 *
 * <p>上游 6.2.33 / 已实现：六个常量 + {@code invoke}（{@code javap -c} 原文就是
 * {@code aload_1; aload_0; invokevirtual Event.setPhase; return}，即 {@code event.setPhase(this)}）。
 * 未实现：无。
 */
public enum EventPriority implements IEventListener {
    /** 最先。 */
    HIGHEST,
    /** 次先。 */
    HIGH,
    /** 默认。 */
    NORMAL,
    /** 次后。 */
    LOW,
    /** 最后（可改事件的那个阶段）。 */
    LOWEST,
    /** 只观察、不改事件：上游 {@code MONITOR} 之后 {@code setCanceled} 会抛 {@code IllegalStateException}。 */
    MONITOR;

    /** 把事件推进到这个阶段：上游 {@code EventPriority.invoke(Event)} 的全部内容。 */
    @Override
    public void invoke(Event event) {
        event.setPhase(this);
    }
}
