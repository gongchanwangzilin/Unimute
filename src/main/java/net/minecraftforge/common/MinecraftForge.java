package net.minecraftforge.common;

import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * Forge 的全局入口（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.MinecraftForge}）。
 *
 * <p>模组加载期最常碰的那一项就是 {@link #EVENT_BUS}：{@code MinecraftForge.EVENT_BUS.addListener(this::onTick)}
 * 之类。它是<b>字段</b>而不是方法，所以类型必须在这个类里声明成上游的类型，否则字节码里的
 * {@code GETSTATIC MinecraftForge.EVENT_BUS:Lnet/minecraftforge/eventbus/api/IEventBus;} 直接链接失败。
 *
 * <p><b>我们的实现范围</b>：{@link #EVENT_BUS} 是同一个进程级总线（与
 * {@code FMLJavaModLoadingContext.get().getModEventBus()} 是<b>两个不同的总线</b>，上游也如此：
 * 一个是 mod 生命周期总线，一个是游戏事件总线）。登记是真的、进加载报告；
 * 派发<b>未实现</b>——见 {@code IEventBus#post}：我们没有 Forge 事件族与派发时机，所以不假装。
 *
 * <p>已知边界：上游的 {@code ForgeChunkManager}/{@code TerritorialStateManager} 一类静态工具类
 * 不在这里实现——它们需要 Forge 的内部状态，我们提供不了（记入我方缺口，不返回假值）。
 */
public final class MinecraftForge {

    /**
     * 游戏事件总线。上游是 {@code public static final IEventBus EVENT_BUS}；这里同样是字段，
     * 因为模组字节码用 {@code GETSTATIC} 取它。
     */
    public static final IEventBus EVENT_BUS = dev.unimute.host.shims.ForgeEventBus.INSTANCE;

    private MinecraftForge() {}

    /**
     * 登记一个带 {@link SubscribeEvent} 方法的对象到游戏事件总线。
     *
     * <p>上游这个方法就是 {@code EVENT_BUS.register(target)}；我们转发到同一条总线，不另立一份登记表。
     */
    public static void register(Object target) {
        EVENT_BUS.register(target);
    }

    /** {@code EVENT_BUS.unregister(target)} 的便捷入口。 */
    public static void unregister(Object target) {
        EVENT_BUS.unregister(target);
    }
}
