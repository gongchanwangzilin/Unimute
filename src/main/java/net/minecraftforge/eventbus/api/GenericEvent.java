package net.minecraftforge.eventbus.api;

/**
 * 泛型事件基类（对标 eventbus 6.0.5 的 {@code GenericEvent<T>}，{@code javap -p} 原文：
 * {@code public class GenericEvent<T> extends Event implements IGenericEvent<T>}，两个构造器
 * {@code GenericEvent()} 与 {@code protected GenericEvent(Class<T>)}，{@code getGenericType()}）。
 *
 * <p>为什么要有它：{@code IEventBus#addGenericListener} 的形参类型里带着它，模组字节码会直接引用这个类；
 * 缺它等于把整族泛型监听器挡在链接期之外。
 */
public class GenericEvent<T> extends Event implements IGenericEvent<T> {

    private Class<T> type;

    public GenericEvent() {}

    protected GenericEvent(Class<T> type) {
        this.type = type;
    }

    /** 泛型实参的类型（上游返回 {@code java.lang.reflect.Type}）。 */
    @Override
    public java.lang.reflect.Type getGenericType() {
        return type;
    }
}
