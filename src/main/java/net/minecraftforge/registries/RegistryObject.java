package net.minecraftforge.registries;

import dev.unimute.host.RegistryBridge;
import java.util.Objects;
import net.minecraft.class_2960;

/**
 * 一个注册项的活句柄（对标 Forge 1.20.1 的 {@code net.minecraftforge.registries.RegistryObject}）。
 *
 * <p>「活」的判据是上游语义：{@link #get()} 在项还没真正落进注册表时**抛 {@link NullPointerException}**，
 * {@link #isPresent()} 此时为 {@code false}。返回 {@code null} 装作成功是不允许的——模组正是按
 * {@code isPresent()} 与 {@code get()} 分叉的，假值会让它在错误的时机拿到一位空对象，然后在别处炸掉，
 * 现场看不到任何与我们有关的证据。
 *
 * <p>已实现：{@link #get()}、{@link #isPresent()}、{@link #getId()}。
 * 未实现：上游的 {@code getKey()}、{@code orElse}、{@code orElseThrow(Supplier)}、{@code ifPresent}、
 * {@code map}、{@code filter}、{@code getModId()}。它们不在此类里声明，调用它们会在链接期得到
 * {@code NoSuchMethodError}，不会拿到一个编造的返回值。
 *
 * <p>落地状态不在这里维护：{@code dev.unimute.host.RegistryBridge} 是唯一知道「哪些项真的进了原版注册表」的一方，
 * 本类只按句柄去问它。这样「有句柄」与「落地了」不会各算一遍。
 *
 * @param <T> 注册值类型
 */
public final class RegistryObject<T> {

    private final String namespace;
    private final String path;
    private final long handle;

    RegistryObject(String namespace, String path, long handle) {
        this.namespace = Objects.requireNonNull(namespace, "namespace");
        this.path = Objects.requireNonNull(path, "path");
        this.handle = handle;
    }

    /**
     * 注册值；还没落地时按上游语义抛 {@link NullPointerException}。
     *
     * @throws NullPointerException 这个项还没进注册表
     */
    @SuppressWarnings("unchecked")
    public T get() {
        return (T) RegistryBridge.landedValue(handle)
                .orElseThrow(() -> new NullPointerException(
                        "RegistryObject " + namespace + ":" + path + " 还没有进注册表（上游语义：get() 此时抛 NPE）"));
    }

    /** 是否真的进了注册表。 */
    public boolean isPresent() {
        return RegistryBridge.landedValue(handle).isPresent();
    }

    /**
     * 注册名 {@code namespace:path}。
     *
     * <p>上游返回 {@code ResourceLocation}；这里直接构造原版类型，因此调用方拿到的是原版对象，
     * 不是我们拼的字符串。
     */
    public class_2960 getId() {
        return new class_2960(namespace, path);
    }

    @Override
    public String toString() {
        return "RegistryObject[" + namespace + ":" + path + "]";
    }
}
