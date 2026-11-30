package net.minecraftforge.common.capabilities;

import java.util.Objects;

import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * 模组登记**自己定义的**能力的时机（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.common.capabilities.RegisterCapabilitiesEvent}）。
 *
 * <p>上游语义：{@code register(Class)} 把「这个接口是一种能力」登记进
 * {@link CapabilityManager}，之后 {@code CapabilityToken} 才取得回来、{@code @CapabilityInject} 才附得上。
 * 真正定义能力的一方（不是使用方）在自己的 mod 构造阶段订阅这个事件。
 *
 * <p><b>公开面按上游 javap</b>：只有 {@code register(Class<T>)} 一个成员。上游 1.20.1 没有
 * {@code registerBlockEntity}/{@code registerItem} 这类细分入口——那是 {@code IItemHandler} 一族的
 * 派发侧（{@code CapabilityManager} 按能力类型查，不按被挂载的对象查），别在这里多长一个。
 *
 * <p><b>我们做到的</b>：登记进同一张表，按类型名规范化后可与 token 的查询互相命中（{@link CapabilityManager#get(String, boolean)}）。
 * <b>我们没做到的</b>：这个事件的**派发**挂在模组总线生命周期上，派发点由总线那一条线负责；
 * 现在订阅到的模组要等那一步接通才会被回调，这件事写在启动摘要里，不藏。
 */
public final class RegisterCapabilitiesEvent extends Event implements IModBusEvent {

    /**
     * 登记一族能力，供别人查询。
     *
     * @param type 能力接口的类型
     */
    public <T> void register(Class<T> type) {
        Objects.requireNonNull(type, "登记能力时类型不能为空");
        CapabilityManager.INSTANCE.get(type.getName(), true);
    }
}
