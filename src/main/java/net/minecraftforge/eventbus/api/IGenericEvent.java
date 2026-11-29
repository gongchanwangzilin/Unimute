package net.minecraftforge.eventbus.api;

/**
 * 泛型事件接口（对标 eventbus 6.0.5 的 {@code IGenericEvent<T>}：{@code java.lang.reflect.Type getGenericType()}）。
 *
 * <p>{@code GenericEvent} 实现它，{@code addGenericListener} 的过滤条件读的就是这里的类型。
 */
public interface IGenericEvent<T> {

    java.lang.reflect.Type getGenericType();
}
