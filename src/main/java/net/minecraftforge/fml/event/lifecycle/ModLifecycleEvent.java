package net.minecraftforge.fml.event.lifecycle;

import java.util.Objects;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * 模组生命周期事件的基类（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.fml.event.lifecycle.ModLifecycleEvent}）。
 *
 * <p>上游成员：构造器 {@code (ModContainer)}、{@code description(): String}、
 * 两个 {@code getIMCStream(...)}、以及包内可见的 {@code getContainer()}。
 *
 * <p><b>未实现</b>：{@code getIMCStream(...)} 需要 {@code InterModComms$IMCMessage} 与 IMC 那套派发，
 * 我们没有。不声明它们——调它会得到 {@code NoSuchMethodError}，不会拿到一个空的 stream 假装「没有消息」。
 */
public class ModLifecycleEvent extends Event implements IModBusEvent {

    private final ModContainer container;

    public ModLifecycleEvent(ModContainer container) {
        this.container = Objects.requireNonNull(container, "container");
    }

    /** 上游：{@code "modid:stage"} 形态的一行描述，报告里认的就是它。 */
    public final String description() {
        return container.getModId() + ":" + stageName();
    }

    /** 这个事件的阶段名：由子类回答（上游同样按子类折成串）。 */
    String stageName() {
        return getClass().getSimpleName();
    }

    ModContainer getContainer() {
        return container;
    }

    @Override
    public String toString() {
        return description();
    }
}
