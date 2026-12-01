package net.minecraftforge.common.capabilities;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.capabilities.CapabilityManager}。
 *
 * <p>上游是个 {@code enum} 单例（{@code INSTANCE}），语义按 {@code javap -c} 原文：
 * <ul>
 *   <li>{@code get(CapabilityToken)} → {@code get(token.getType(), false)}：**缺席就新建一份、但不登记**。
 *       模组的惯用法正是靠这一路先拿到身份，再由 {@code RegisterCapabilitiesEvent} 登记；所以这里既不抛也不给空。</li>
 *   <li>{@code get(String, true)}（登记那一路）：已登记过再登记**直接抛**
 *       {@code IllegalArgumentException: Cannot register capability implementation multiple times : <type>}，
 *       不静默覆盖。</li>
 *   <li>同一类型名只可能对应一份实例——模组按 {@code ==} 判断能力，两份实例会让所有判断一起失败。</li>
 * </ul>
 *
 * <p><b>我们答的是什么</b>：{@code ForgeCapabilities} 的四族（物品/流体/流体容器/能量）登记进来，
 * 模组用 token 取这四族时拿到的就是那几份静态字段的同一实例。
 *
 * <p><b>与上游的唯一差异</b>：上游用 {@code IdentityHashMap} + {@code String.intern()}，我们用
 * {@link #canonical(String)} 折出的规范名 + {@code ConcurrentHashMap}。等价性够用，因为两边都保证
 * 「同一个类型名只有一份实例」，而名字规范化（内部名 {@code a/b/C} 与点分名 {@code a.b.C}）只在
 * {@link #canonical(String)} 一处做。
 */
public enum CapabilityManager {

    /** 上游的单例形态（{@code CapabilityManager.INSTANCE}）；我们同样只给一份。 */
    INSTANCE;

    /** 规范类型名 → 能力实例。按**类型**索引是 token 的唯一用途。 */
    private final Map<String, Capability<?>> byType = new ConcurrentHashMap<>();

    /** 能力短名 → 能力实例（{@code ForgeCapabilities} 侧的索引，用于「同一族只许一份」的自检）。 */
    private final Map<String, Capability<?>> byName = new ConcurrentHashMap<>();

    /**
     * 按 token 取能力。这一路传 {@code auto=false}：缺席时新建一份返回、**不登记**。
     */
    @SuppressWarnings("unchecked")
    public static <T> Capability<T> get(CapabilityToken<T> token) {
        return (Capability<T>) (Capability<?>) INSTANCE.get(token.getType(), false);
    }

    /**
     * 按类型名取能力，缺席时新建；{@code auto} 为上游那个布尔，{@code true} 时当场登记，重复登记直接抛。
     *
     * <p>名字规范化只走 {@link #canonical(String)}：上游传内部名（{@code net/minecraftforge/items/IItemHandler}），
     * token 给点分名。两边在同一个函数里折成同一个键，否则「登记了却取不到」会出现两次，而两次都会被记成模组的错。
     */
    @SuppressWarnings("unchecked")
    public Capability<Object> get(String typeName, boolean auto) {
        String key = canonical(typeName);
        Capability<Object> found = (Capability<Object>) byType.computeIfAbsent(key,
                k -> new Capability<>(k.substring(k.lastIndexOf('.') + 1)));
        if (auto) {
            register(found, key);
        } else {
            byName.put(found.getName(), found);
        }
        return found;
    }

    /** 登记一族能力：命名与类型名都要给，缺一个就无法被 token 找到。这是**唯一**的登记点。 */
    @SuppressWarnings("unchecked")
    static <T> Capability<T> register(Capability<T> capability, String typeName) {
        String key = canonical(typeName);
        if (capability.isRegistered()) {
            throw new IllegalArgumentException(
                    "Cannot register capability implementation multiple times : " + typeName);
        }
        Capability<?> existing = INSTANCE.byType.putIfAbsent(key, capability);
        if (existing != null && existing != capability) {
            throw new IllegalStateException("能力类型 " + typeName + " 被登记了两份（已有 " + existing
                    + "，又来 " + capability + "）：同一族能力的身份必须唯一，否则模组的 == 判断会失败");
        }
        INSTANCE.byName.put(capability.getName(), capability);
        capability.onRegister();
        return capability;
    }

    /** 内部名与点分名折成同一个键：这是「同一件事两种写法」的唯一入口。 */
    private static String canonical(String typeName) {
        return typeName.replace('/', '.');
    }
}
