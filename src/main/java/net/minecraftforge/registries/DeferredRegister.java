package net.minecraftforge.registries;

import dev.unimute.host.RegistryBridge;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import net.minecraftforge.eventbus.api.IEventBus;

/**
 * Forge 延迟注册器（对标 Forge 1.20.1 的 {@code net.minecraftforge.registries.DeferredRegister}）。
 *
 * <p>上游语义分两步，本类严格按这两步实现：
 * <ol>
 *   <li>{@link #register(String, Supplier)} <b>只登记延迟项</b>，不落地；返回的 {@link RegistryObject}
 *       在真正落地之前 {@code isPresent()==false}、{@code get()} 抛 NPE。</li>
 *   <li>{@link #register(IEventBus)} 是落地时刻：上游会在总线收到 {@code RegisterEvent} 时把延迟项塞进真注册表。</li>
 * </ol>
 *
 * <p>我们的事件总线还没接进启动路径，所以第二步<b>不执行</b>、也<b>不装作执行</b>：
 * {@code dev.unimute.host.RegistryBridge} 为它产出一条能力缺口记录并点名 {@code DeferredRegister@<modId>}，
 * 启动摘要里逐条打印。静默 no-op 会让模组以为注册成功，然后在第一次 {@code get()} 时以 NPE 收场，
 * 而日志里什么都没有——那是我们最贵的失败形态。
 *
 * <p>已实现：{@link #create(IForgeRegistry, String)}、{@link #register(String, Supplier)}、
 * {@link #register(IEventBus)}（产出缺口记录，见上）。
 * 未实现：上游的 {@code register(IEventBus, Class)}、{@code getRegistryKey()}、{@code register(RegistryBuilder)}、
 * {@code addCallback}、{@code getEntries}。它们不在此类里声明，调用它们会在链接期得到 {@code NoSuchMethodError}。
 *
 * @param <T> 注册值类型
 */
public final class DeferredRegister<T> {

    private final IForgeRegistry<T> registry;
    private final String namespace;
    private final List<RegistryObject<T>> entries = new ArrayList<>();

    private DeferredRegister(IForgeRegistry<T> registry, String namespace) {
        this.registry = registry;
        this.namespace = Objects.requireNonNull(namespace, "namespace");
    }

    /**
     * 建一个延迟注册器。
     *
     * @param registry  目标注册表句柄；上游这里是 {@code ForgeRegistries.ITEMS} 这类实例。我们还不提供
     *                  {@code ForgeRegistries}，因此这个参数可能为 {@code null}——落地时目标注册表识别不出来
     *                  会按能力缺口记录并点名，不会猜一张表。
     * @param namespace 模组的命名空间，{@code register(path)} 拼成 {@code namespace:path}
     */
    public static <T> DeferredRegister<T> create(IForgeRegistry<T> registry, String namespace) {
        return new DeferredRegister<>(registry, namespace);
    }

    /**
     * 登记一条延迟项（不落地）。
     *
     * @param path     资源路径，与 {@code namespace} 拼成注册名
     * @param supplier 造注册值的工厂；上游在落地那一刻才调用它，这里同样只在落地时调用
     * @return 绑定这条延迟项的活句柄
     */
    public RegistryObject<T> register(String path, Supplier<T> supplier) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(supplier, "supplier");
        RegistryObject<T> object = new RegistryObject<>(namespace, path, RegistryBridge.deferred(namespace, path, registry, supplier));
        entries.add(object);
        return object;
    }

    /**
     * 落地时刻：上游把全部延迟项挂到 TOTAL 级的 {@code RegisterEvent} 上。
     *
     * <p>我们的事件总线还没接进启动路径，因此这一路<b>不落地、不静默</b>：登记一条
     * {@code REGISTRY_UNMAPPED} 能力缺口，点名 {@code DeferredRegister@<modId>}，由启动摘要逐条打印。
     *
     * @param eventBus 模组自己的总线（上游取 {@code FMLJavaModLoadingContext.get().getModEventBus()}）
     */
    public void register(IEventBus eventBus) {
        RegistryBridge.deferredToBus(namespace, entries.size());
    }

    /**
     * 这个延迟注册器登记过的全部句柄（上游 {@code Collection<RegistryObject<T>>}）。
     *
     * <p>拿到的句柄在落地之前 {@code isPresent()==false}，与 {@link #register(String, Supplier)} 的返回值是同一批对象——
     * 这里不复制、不重置状态，视图与句柄是同一份事实。
     */
    public java.util.Collection<RegistryObject<T>> getEntries() {
        return List.copyOf(entries);
    }

    @Override
    public String toString() {
        return "DeferredRegister[" + namespace + " entries=" + entries.size() + "]";
    }
}
