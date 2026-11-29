package dev.unimute.host.shims;

import dev.unimute.host.ForgeBusBridge;
import java.util.function.Consumer;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;

/**
 * Forge 事件总线的实现：{@code FMLJavaModLoadingContext.get().getModEventBus()} 与
 * {@code MinecraftForge.EVENT_BUS} 拿到的是<b>同一个</b>实例。
 *
 * <p><b>为什么它是源码类而不是运行期生成的字节</b>：它实现的 {@link IEventBus} 由宿主加载器独占定义，
 * 而这个类必须由<b>同一个</b>加载器定义，否则「它实现的接口」与「模组看到的接口」是两个不同的
 * {@code Class}，跨模组登记监听器时直接 {@code IllegalAccessError}。所以它和
 * {@code net/minecraftforge/**} 一起放在宿主加载器的独占表里（见 {@code HostClassLoader#EXCLUSIVE_PREFIXES}）。
 *
 * <p><b>上游语义与我们的边界</b>：
 * <ul>
 *   <li>{@code register}/{@code unregister}/{@code addListener} 是真的：登记进 {@link ForgeBusBridge}，
 *       逐条进入加载报告（谁登记了、为什么派发不到）。</li>
 *   <li>{@code post} <b>未实现</b>：我们没有 Forge 事件的派发时机与事件族。抛
 *       {@link UnsupportedOperationException} 并说清原因，而不是返回一个假事件——返回假事件会让模组
 *       以为结果生效了。</li>
 * </ul>
 */
public final class ForgeEventBus implements IEventBus {

    /**
     * 全进程唯一的实例：所有拿到它的模组登记在同一张表上。
     *
     * <p>字段类型声明成 {@link IEventBus}（不是 {@code ForgeEventBus}）不是风格问题：生成出来的
     * {@code FMLJavaModLoadingContext#getModEventBus()} 用 {@code GETSTATIC ... INSTANCE:LIEventBus;}
     * 取它，字段描述符必须逐字相同，否则运行期是 {@code NoSuchFieldError}。
     */
    public static final IEventBus INSTANCE = new ForgeEventBus();

    private ForgeEventBus() {}

    /** 我方的单例（供体内代码直接取，不经反射）。 */
    public static IEventBus instance() {
        return INSTANCE;
    }

    @Override
    public void register(Object target) {
        ForgeBusBridge.addListener(target);
    }

    @Override
    public void unregister(Object target) {
        ForgeBusBridge.removeListener(target);
    }

    @Override
    public Event post(Event event) {
        throw new UnsupportedOperationException(
                "本加载器尚未实现 Forge 事件派发（没有对应的事件族与派发时机）：post(" + event + ") 无法执行");
    }

    @Override
    public void addListener(Consumer<?> listener) {
        ForgeBusBridge.addListener(listener);
    }

    @Override
    public void addListener(EventPriority priority, Consumer<?> listener) {
        ForgeBusBridge.addListener(priority.name(), listener);
    }
}
