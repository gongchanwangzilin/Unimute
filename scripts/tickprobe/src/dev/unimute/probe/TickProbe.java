package dev.unimute.probe;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 沙箱用的客户端 tick 探针：只做一件事——把客户端主循环的 tick 计数打到 stdout。
 *
 * <p>为什么需要它：引导链的验收口径是「日志里有 {@code Created: ...-atlas} 且 tick 计数在上升」，
 * 而原版 1.20.1 客户端不打任何按 tick 的日志行。"进程没退出" 证明不了主循环在跑，
 * 所以必须要有一个在 {@code ClientTickEvent} 上真的被回调到的观察者。
 *
 * <p>它不注册任何游戏内容、不改任何类：{@code @Mod} 构造器里只把本对象挂到 Forge 事件总线。
 * 每一百个 tick 打一行 {@code TICKPROBE <token> ticks=N}，token 是源码常量，只可能来自这一份 jar。
 */
@Mod(TickProbe.MOD_ID)
public final class TickProbe {

    /** mod id：同时出现在 {@code mods.toml} 与实际加载的模组清单里。 */
    public static final String MOD_ID = "unimutetickprobe";

    /** 令牌：证据可追溯到这一份源码，现场生成后不再改动。 */
    public static final String TOKEN = "TICKPROBE-6b0f4c1e-9d7a-4a51-b0c3-2f5d8a1e77c4";

    private static int ticks;

    /** Forge 用这个构造器实例化模组。 */
    public TickProbe() {
        MinecraftForge.EVENT_BUS.register(this);
        report("registered");
    }

    /** 客户端主循环每个 tick 调两次（START / END），只数 END。 */
    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        ticks++;
        if (ticks % 100 == 0) {
            report("tick");
        }
    }

    private static void report(String what) {
        System.out.println(TOKEN + " " + what + " ticks=" + ticks);
    }
}
