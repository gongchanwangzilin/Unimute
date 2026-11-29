package net.minecraftforge.common.capabilities;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.capabilities.CapabilityManager}。
 *
 * <p>上游是个 {@code enum} 单例（{@code INSTANCE}），对外只有一个真正有用的入口：
 * {@code get(CapabilityToken<T>)} —— 按 token 声称的类型名找回那一族能力。
 *
 * <p><b>我们答的是什么</b>：{@code ForgeCapabilities} 的四族（物品/流体/流体容器/能量）在类初始化时
 * 登记进来，模组**用 token 取这四族**时能拿到与 {@code ForgeCapabilities} 静态字段**同一份实例**——
 * 身份一致是这一族的全部语义（模组按 {@code ==} 判断能力）。
 *
 * <p><b>我们没做到的</b>：模组在 {@code RegisterCapabilitiesEvent} 里登记**自己的**能力这一条路还没接
 * （那个事件不在我们的派发面上）。所以 {@code get(token)} 认不出未知类型时**抛**并点名类型，
 * 而不是凭空造一份新的——造出来的能力没有任何人与之匹配，报错会指向模组。
 */
public enum CapabilityManager {

    /** 上游的单例形态（{@code CapabilityManager.INSTANCE}）；我们同样只给一份。 */
    INSTANCE;

    /** 类型名 → 能力实例。按**类型**索引是 token 的唯一用途。 */
    private final Map<String, Capability<?>> byType = new ConcurrentHashMap<>();

    /** 能力短名 → 能力实例（{@code ForgeCapabilities} 侧的索引，用于「同一族只许一份」的自检）。 */
    private final Map<String, Capability<?>> byName = new ConcurrentHashMap<>();

    public static <T> Capability<T> get(CapabilityToken<T> token) {
        return INSTANCE.find(token);
    }

    /** 登记一族能力：命名与类型名都要给，缺一个就无法被 token 找到。 */
    static <T> Capability<T> register(Capability<T> capability, String typeName) {
        return INSTANCE.put(capability, typeName);
    }

    private <T> Capability<T> put(Capability<T> capability, String typeName) {
        Capability<?> existing = byType.putIfAbsent(typeName, capability);
        if (existing != null && existing != capability) {
            throw new IllegalStateException("能力类型 " + typeName + " 被登记了两份（已有 " + existing
                    + "，又来 " + capability + "）：同一族能力的身份必须唯一，否则模组的 == 判断会失败");
        }
        byName.put(capability.getName(), capability);
        capability.onRegister();
        return capability;
    }

    @SuppressWarnings("unchecked")
    private <T> Capability<T> find(CapabilityToken<T> token) {
        String type = token.getType();
        Capability<?> found = byType.get(type);
        if (found != null) {
            return (Capability<T>) found;
        }
        throw new UnsupportedOperationException("能力 " + type + " 不在我们已登记的族里（现有 "
                + byType.keySet() + "）；模组在 RegisterCapabilitiesEvent 里登记自己的能力这条路我们还没接");
    }
}
