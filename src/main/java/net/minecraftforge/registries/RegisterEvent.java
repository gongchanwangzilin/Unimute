package net.minecraftforge.registries;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;
import dev.unimute.host.RegistryBridge;
import net.minecraft.class_2960;
import net.minecraft.class_5321;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * 「这张注册表现在可以收了」的事件（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.registries.RegisterEvent}）。
 *
 * <p>模组在 mod 总线上写两行之一：
 * <pre>{@code
 * event.register(Registries.ITEM, new ResourceLocation(MODID, "foo"), ITEM_SUPPLIER);
 * event.register(Registries.BLOCK, id -> id.register(new ResourceLocation(MODID, "bar"), BAR));
 * }</pre>
 * 所以落地只有一条路：交给 {@code RegistryBridge} 写进<b>原版注册表本身</b>，与延迟注册项共用同一份落地实现
 * 与同一条缺口出口（{@link RegistryBridge#registerNow}）。这里不另存一份清单再二次搬运——
 * 二次搬运会让「模组注册了」与「游戏里有」变成两件事。
 *
 * <p><b>与上游的差异，逐条列清</b>（宁可少一个成员，也不给假值）：
 * <ul>
 *   <li>注册表类型在源码里写作 {@code Object}，因为我们的编译期没有 MC 注册表接口的字段类型依赖
 *       （{@code Registry} 的 {@code Keyable} 父接口在 datafixerupper 里，那个包不在编译期可见范围）。
 *       模组用到的两个 {@code register(ResourceKey, …)} 重载描述符里只有 {@code ResourceKey} 与
 *       {@code Supplier}/{@code Consumer}，与上游逐字一致；</li>
 *   <li>{@code getVanillaRegistry()} <b>不声明</b>：它的描述符要求 {@code net.minecraft.class_2378} 出现在
 *       我们的编译期，模组调它会得到 {@code NoSuchMethodError}（明确），而不是一个编造的返回值；</li>
 *   <li>{@code getForgeRegistry()} 返回我们的表句柄。</li>
 * </ul>
 */
public class RegisterEvent extends Event implements IModBusEvent {

    private final class_5321<?> registryKey;
    private final IForgeRegistry<Object> forgeRegistry;
    private final Object vanillaRegistry;

    /**
     * @param registryKey 这张注册表的键（{@code Registries.ITEM} 这类）
     * @param forgeRegistry 我们的表句柄（与 {@code vanillaRegistry} 是同一张表）
     * @param vanillaRegistry 原版注册表实例：落地就落在它上面，类型只能是 {@code Object}（见类注释）
     */
    public RegisterEvent(class_5321<?> registryKey, IForgeRegistry<Object> forgeRegistry, Object vanillaRegistry) {
        this.registryKey = Objects.requireNonNull(registryKey, "registryKey");
        this.forgeRegistry = Objects.requireNonNull(forgeRegistry, "forgeRegistry");
        this.vanillaRegistry = Objects.requireNonNull(vanillaRegistry, "vanillaRegistry");
    }

    /** 直接给 id 与工厂；值在落地那一刻才取（上游同样是延迟取）。 */
    public <T> void register(class_5321<?> key, class_2960 id, Supplier<T> supplier) {
        requireSameRegistry(key, id);
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(supplier, "supplier");
        RegistryBridge.registerNow(vanillaRegistry, id.method_12832(), id.method_12836(), supplier);
    }

    /** 回调式签名：模组拿一个 helper 逐个注册（最常见的写法）。 */
    public <T> void register(class_5321<?> key, Consumer<RegisterHelper<T>> consumer) {
        requireSameRegistry(key, null);
        Objects.requireNonNull(consumer, "consumer").accept(new Helper<>(vanillaRegistry));
    }

    public class_5321<?> getRegistryKey() {
        return registryKey;
    }

    @SuppressWarnings("unchecked")
    public <T> IForgeRegistry<T> getForgeRegistry() {
        return (IForgeRegistry<T>) (IForgeRegistry<?>) forgeRegistry;
    }

    @Override
    public String toString() {
        return "RegisterEvent[registry=" + registryKey + "]";
    }

    /**
     * 事件自己带的那张表只对得上同一个键：拿另一张表的键往这张表里写，落点就错了。
     * 上游按「这张表正在被注册」派发，不存在这个错配；我们把它显式拒掉，而不是写进一张不相干的表。
     */
    private void requireSameRegistry(class_5321<?> key, class_2960 id) {
        if (!Objects.equals(key, registryKey)) {
            throw new IllegalStateException("RegisterEvent 的注册表键对不上：事件带的是 " + registryKey
                    + "，调用方给的是 " + key + (id == null ? "" : "（id=" + id + "）")
                    + "；往另一张表里写会落错位置");
        }
    }

    /** 上游 {@code RegisterEvent.RegisterHelper}：默认方法把 {@code String} / {@code ResourceKey} 折成 id。 */
    public interface RegisterHelper<T> {

        /** 上游默认方法：{@code register(new ResourceLocation(name), value)}。 */
        default void register(String name, T value) {
            register(new class_2960(name), value);
        }

        /** 上游默认方法：用键里的 id。 */
        default void register(class_5321<T> key, T value) {
            register(key.method_29177(), value);
        }

        void register(class_2960 id, T value);
    }

    /** helper 的唯一实现：落地就是写原版注册表，没有中转清单。 */
    private static final class Helper<T> implements RegisterHelper<T> {

        private final Object registry;

        Helper(Object registry) {
            this.registry = registry;
        }

        @Override
        public void register(class_2960 id, T value) {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(value, "value");
            RegistryBridge.registerNow(registry, id.method_12832(), id.method_12836(), () -> value);
        }
    }
}
