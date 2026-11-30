package net.minecraftforge.client.event;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * 登记提示框组件的客户端工厂（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.event.RegisterClientTooltipComponentFactoriesEvent}）。
 *
 * <p>语料里 {@code register(Class, Function)} 11 次：模组为自己的 {@code TooltipComponent}
 * 交一个「怎么画」的工厂。没有这一步，模组的提示框组件在客户端画不出来。
 *
 * <p><b>已实现</b>：真登记、同类重复登记立刻拒绝。
 * <b>未实现</b>：把表交给提示框渲染（装配点还没有这一层）。
 */
public class RegisterClientTooltipComponentFactoriesEvent extends Event implements IModBusEvent {

    private final Map<Class<?>, Function<?, ?>> factories = new LinkedHashMap<>();

    public RegisterClientTooltipComponentFactoriesEvent() {}

    /** 为某种提示框组件登记客户端工厂。 */
    public <T> void register(Class<T> componentType, Function<? super T, ?> factory) {
        Objects.requireNonNull(componentType, "提示框组件类型");
        Objects.requireNonNull(factory, "客户端工厂");
        Function<?, ?> previous = factories.putIfAbsent(componentType, factory);
        if (previous != null) {
            throw new IllegalStateException("CLIENT_TOOLTIP_FACTORY_DUPLICATE: 提示框组件 " + componentType.getName()
                    + " 已经有客户端工厂登记过（重复登记是模组冲突）");
        }
    }

    /** 本次登记的工厂（装配点读它）。 */
    public Map<Class<?>, Function<?, ?>> factories() {
        return Map.copyOf(factories);
    }
}
