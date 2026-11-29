package net.minecraftforge.fml.event;

/**
 * 「这个事件在模组自己的事件总线上派发」的标记（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.fml.event.IModBusEvent}）。
 *
 * <p>上游它是一个空接口，唯一作用是让派发方把事件路由到 {@code FMLJavaModLoadingContext#getModEventBus()}
 * 而不是 {@code MinecraftForge#EVENT_BUS}。所以这里也只声明接口本身：**没有成员可缺**，
 * 模组字节码对它的引用只有 {@code instanceof} 与描述符，二者都只看类型存在。
 */
public interface IModBusEvent {}
