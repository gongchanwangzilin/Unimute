package net.minecraftforge.fml.event.config;

import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.config.IConfigEvent;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * 配置生命周期事件的基类（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名类与三个嵌套子类，
 * 构造器可见性与成员按 {@code javap -p} 对齐：**基类构造器是包内可见**，三个子类各有一个 public 构造器）。
 *
 * <p>上游形状：{@code extends Event implements IModBusEvent, IConfigEvent}，持有 {@link ModConfig}，
 * 唯一公开成员是 {@link #getConfig()}。三个子类 {@link Loading}、{@link Reloading}、{@link Unloading}
 * 只差类型——模组按类型订阅（{@code @SubscribeEvent void on(ModConfigEvent.Reloading e)}），
 * 所以类型本身是判据，不能合成一个带枚举的事件。
 */
public class ModConfigEvent extends Event implements IModBusEvent, IConfigEvent {

    private final ModConfig config;

    ModConfigEvent(ModConfig config) {
        this.config = config;
    }

    @Override
    public ModConfig getConfig() {
        return config;
    }

    /** 配置第一次加载完成（上游嵌套类 {@code ModConfigEvent$Loading}）。 */
    public static class Loading extends ModConfigEvent {
        public Loading(ModConfig config) {
            super(config);
        }
    }

    /** 配置被重载（{@code /reload} 或文件变化；上游 {@code ModConfigEvent$Reloading}）。 */
    public static class Reloading extends ModConfigEvent {
        public Reloading(ModConfig config) {
            super(config);
        }
    }

    /** 配置被卸载（上游 {@code ModConfigEvent$Unloading}）。 */
    public static class Unloading extends ModConfigEvent {
        public Unloading(ModConfig config) {
            super(config);
        }
    }
}
