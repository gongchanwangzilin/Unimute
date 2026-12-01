package net.minecraftforge.fml.config;

import java.util.function.Function;
import net.minecraftforge.eventbus.api.Event;

/**
 * 配置生命周期事件的公共面（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名接口，
 * 成员与 {@code CONFIGCONFIG} 的三对工厂按 {@code javap -p} 对齐）。
 *
 * <p>上游用 {@link ConfigConfig} 记录三个工厂，{@code loading/reloading/unloading} 三个静态方法各自
 * 委托对应工厂造事件；{@link #self()} 让订阅者把事件当自己的类型用（泛型 + 擦除后仍是 {@code Event}）。
 * 全部实现，语义与上游一致：三个静态方法的返回类型是接口本身，具体实现由 {@code CONFIGCONFIG} 决定。
 *
 * <p><b>为什么工厂是数据而不是写死的 switch</b>：上游把「哪三个类代表哪三种配置事件」做成可替换的记录，
 * NeoForge 那边换了自己的事件类也只改这一处。我们照抄这个形状，等 NeoForge 面接进来时不用改调用方。
 */
public interface IConfigEvent {

    /** 三个工厂：加载 / 重载 / 卸载，各自把 {@link ModConfig} 包成事件。 */
    ConfigConfig CONFIGCONFIG = new ConfigConfig(
            net.minecraftforge.fml.event.config.ModConfigEvent.Loading::new,
            net.minecraftforge.fml.event.config.ModConfigEvent.Reloading::new,
            net.minecraftforge.fml.event.config.ModConfigEvent.Unloading::new);

    /** 重载事件（上游 {@code CONFIGCONFIG.reloading().apply(config)}）。 */
    static IConfigEvent reloading(ModConfig config) {
        return CONFIGCONFIG.reloading().apply(config);
    }

    /** 加载事件。 */
    static IConfigEvent loading(ModConfig config) {
        return CONFIGCONFIG.loading().apply(config);
    }

    /** 卸载事件。 */
    static IConfigEvent unloading(ModConfig config) {
        return CONFIGCONFIG.unloading().apply(config);
    }

    /** 这条事件对应的配置。 */
    ModConfig getConfig();

    /** 把这条事件当自己的具体类型用（上游默认方法，等价于一次不检查的转换）。 */
    @SuppressWarnings("unchecked")
    default <T extends Event & IConfigEvent> T self() {
        return (T) this;
    }

    /** 三个事件工厂（上游 record，分量顺序 {@code loading, reloading, unloading}）。 */
    record ConfigConfig(
            Function<ModConfig, IConfigEvent> loading,
            Function<ModConfig, IConfigEvent> reloading,
            Function<ModConfig, IConfigEvent> unloading) {}
}
