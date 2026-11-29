package dev.unimute.host.shims;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Forge 扩展点登记表。
 *
 * <p><b>为什么需要它</b>：真实制品 {@code cloth-config-11.1.136-forge.jar} 的入口点在构造器里调
 * {@code ModLoadingContext.get().registerExtensionPoint(Class, Supplier)}，我们那版垫片没有这个成员，
 * 于是 {@code entrypoints failed mod=cloth_config slot=INIT code=MOD_CLASS_LINK_FAILED
 * NoSuchMethodError: 'void net.minecraftforge.fml.ModLoadingContext.registerExtensionPoint(Class, Supplier)'}。
 * 补成员只是第一步：上游这个调用**有后果**（登记之后按类型查得到），所以不能写成空方法返回假值。
 *
 * <p><b>上游语义（1.20.1 / 47.x）</b>：{@code ModLoadingContext#registerExtensionPoint} 把
 * 「扩展点类型 → 供应者」记进当前活动容器，之后的阶段按 {@code (类型, 容器)} 取用；
 * 1.20.1 里真正被读的扩展点只有 {@code IExtensionPoint.DisplayTest}（服务端版本协商）。
 *
 * <p><b>我们的实现范围与已知边界</b>：登记是真的、有类型的（类型不允许重复登记，重复即抛——
 * 上游同一个类型在同一个容器里只登记一次，重复就是我们或模组有一方写错了）；取用接口<b>目前没有调用方</b>，
 * 因为我们是客户端加载器，还没有远端版本握手那一步。将来接联机校验时读的也是这张表，
 * 所以现在不做「查不到就给默认值」的静默降级：没有调用方的东西不许先长出假语义。
 */
public final class ExtensionPoints {

    /** 已登记的扩展点：类型 → 供应者；用插入序，报告里按登记顺序列。 */
    private static final Map<Class<?>, Supplier<?>> REGISTERED = new LinkedHashMap<>();

    private ExtensionPoints() {}

    /**
     * 登记一个扩展点。
     *
     * @param type 扩展点类型（上游是 {@code Class<? extends IExtensionPoint<T>>}，垫片按擦除后的 {@code Class} 收）
     * @param extension 扩展点实例的供应者；上游允许为 {@code null} 表示「显式不提供」，这里同样放行并记下来
     * @throws IllegalArgumentException 类型为 {@code null}，或同一个类型被登记第二次
     */
    public static synchronized void register(Class<?> type, Supplier<?> extension) {
        Objects.requireNonNull(type, "扩展点类型不能为 null：上游的键就是这个 Class");
        if (REGISTERED.containsKey(type)) {
            throw new IllegalArgumentException("扩展点 " + type.getName()
                    + " 被登记了两次；上游同一个类型只允许登记一次，重复说明调用方或我们至少有一方写错了");
        }
        REGISTERED.put(type, extension);
    }

    /** 已登记的条数（启动台账用）。 */
    public static synchronized int size() {
        return REGISTERED.size();
    }

    /** 已登记的类型名，按登记顺序；启动台账用它给出「模组登记了什么」的正面证据。 */
    public static synchronized String describe() {
        StringBuilder text = new StringBuilder();
        for (Class<?> type : REGISTERED.keySet()) {
            if (text.length() > 0) {
                text.append(',');
            }
            text.append(type.getName());
        }
        return text.toString();
    }
}
