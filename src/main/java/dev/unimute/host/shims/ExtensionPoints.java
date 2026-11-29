package dev.unimute.host.shims;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Forge 扩展点登记表：键是 <b>（模组 id, 扩展点类型）</b>，值是供应者。
 *
 * <p><b>为什么需要它</b>：真实制品 {@code cloth-config-11.1.136-forge.jar} 的入口点在构造器里调
 * {@code ModLoadingContext.get().registerExtensionPoint(Class, Supplier)}，我们那版垫片没有这个成员，
 * 于是 {@code entrypoints failed mod=cloth_config slot=INIT code=MOD_CLASS_LINK_FAILED
 * NoSuchMethodError: 'void net.minecraftforge.fml.ModLoadingContext.registerExtensionPoint(Class, Supplier)'}。
 * 补成员只是第一步：上游这个调用**有后果**（登记之后按类型查得到），所以不能写成空方法返回假值。
 *
 * <p><b>上游语义（1.20.1 / 47.x）</b>：{@code ModLoadingContext#registerExtensionPoint} 把「扩展点类型 → 供应者」
 * 记进<b>当前活动容器</b>，之后按 {@code (容器, 类型)} 取用
 * （{@code ModContainer#getCustomExtension(Class)}、{@code ConfigScreenHandler#getScreenFactoryFor(IModInfo)}）。
 * 所以键里必须有模组 id：上游的容器是一个模组一份，登记表自然也是。
 *
 * <p><b>上一版把键写成「只有类型」是错的，而且是会杀正常模组的那种错。</b>上一个 Forge 模组与下一个 Forge
 * 模组都会登记 {@code ConfigScreenHandler.ConfigScreenFactory}（有配置屏的模组都这么写），按类型做唯一键时
 * 第二个模组进来就直接抛「登记了两次」——玩家看到的是一屏报错，而两个模组都是对的。同一个模组重复登记同一类型
 * 才是上游不允许的形态，那种情况下抛是对的。
 *
 * <p><b>已知边界</b>：{@code getCustomExtension} 这一族还没在 {@code ModContainer} 上落地（见那个类的说明），
 * 现在读这张表的只有 {@code ConfigScreenHandler#getScreenFactoryFor}。
 */
public final class ExtensionPoints {

    /** 模组 id → （扩展点类型 → 供应者）；两层都用插入序，报告里按登记顺序列。 */
    private static final Map<String, Map<Class<?>, Supplier<?>>> REGISTERED = new LinkedHashMap<>();

    private ExtensionPoints() {}

    /**
     * 登记一个扩展点。
     *
     * @param modId 登记它的模组 id（上游是「当前活动容器」的 id）
     * @param type 扩展点类型（上游是 {@code Class<? extends IExtensionPoint<T>>}，垫片按擦除后的 {@code Class} 收）
     * @param extension 扩展点实例的供应者；上游允许为 {@code null} 表示「显式不提供」，这里同样放行并记下来
     * @throws IllegalArgumentException 模组 id 为空、类型为 {@code null}，或同一个模组的同一个类型被登记第二次
     */
    public static synchronized void register(String modId, Class<?> type, Supplier<?> extension) {
        if (modId == null || modId.isBlank()) {
            throw new IllegalArgumentException("模组 id 为空：扩展点是按容器登记的，没有 id 就没有取用它的键");
        }
        Objects.requireNonNull(type, "扩展点类型不能为 null：上游的键就是这个 Class");
        Map<Class<?>, Supplier<?>> byType = REGISTERED.computeIfAbsent(modId, id -> new LinkedHashMap<>());
        if (byType.containsKey(type)) {
            throw new IllegalArgumentException("模组 " + modId + " 把扩展点 " + type.getName()
                    + " 登记了两次；上游同一个容器里同一个类型只允许登记一次，重复说明调用方写错了");
        }
        byType.put(type, extension);
    }

    /**
     * 按（模组 id, 类型）取一个供应者。
     *
     * <p>不存在时回 {@link Optional#empty()}：这是「这个模组没登记过这个扩展点」的表示，与
     * 「登记过但显式给了 {@code null}」在类型上分得开——后者会在这里拿到一个非空 {@code Optional}，
     * 由调用方按上游语义决定怎么读。
     */
    public static synchronized Optional<Supplier<?>> find(String modId, Class<?> type) {
        Objects.requireNonNull(modId, "modId");
        Objects.requireNonNull(type, "type");
        Map<Class<?>, Supplier<?>> byType = REGISTERED.get(modId);
        return byType == null ? Optional.empty() : Optional.ofNullable(byType.get(type));
    }

    /** 已登记的条数（启动台账用）。 */
    public static synchronized int size() {
        int total = 0;
        for (Map<Class<?>, Supplier<?>> byType : REGISTERED.values()) {
            total += byType.size();
        }
        return total;
    }

    /** 已登记的 {@code 模组:类型} 列表，按登记顺序；启动台账用它给出「模组登记了什么」的正面证据。 */
    public static synchronized String describe() {
        StringBuilder text = new StringBuilder();
        REGISTERED.forEach((modId, byType) -> byType.keySet().forEach(type -> {
            if (text.length() > 0) {
                text.append(',');
            }
            text.append(modId).append(':').append(type.getName());
        }));
        return text.toString();
    }
}
