package dev.unimute.host.shims;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * 一张注册表的宿主侧句柄：{@code ForgeRegistries.ITEMS} 这类静态字段拿到的就是它。
 *
 * <p><b>它只做一件事</b>：保证「同一张表永远同一个实例」。实现（取值、注册、标签、数字 id）都在上游面那个
 * 类型里（{@link ForgeRegistry}），因为模组链接的是那个名字与那些描述符；这个类只是宿主侧的唯一实例工厂，
 * 外加把 {@code registryKeyName()} 这个宿主内部身份入口留给 {@code RegistryBridge}。
 *
 * <p>为什么唯一实例必须由宿主保证：上游 {@code ForgeRegistries.ITEMS == RegistryManager.ACTIVE.getRegistry(...)}
 * 成立，模组会拿它做身份比较或当 Map 键。每次 new 一个，比较就静默为假——不崩、不报错，模组走错分支，
 * 最后记到模组头上。这也是「同名不是缺席」的同族：同一个东西在两个地方答出两个身份。
 */
public final class ForgeRegistryHandle extends ForgeRegistry<Object> {

    /** 按表名发的唯一实例表。 */
    private static final ConcurrentHashMap<String, ForgeRegistryHandle> CANONICAL = new ConcurrentHashMap<>();

    private ForgeRegistryHandle(String registryName) {
        super(registryName);
    }

    /**
     * 取一张表的句柄；名字形如 {@code minecraft:item}。
     *
     * <p>同一名字永远返回同一实例。实例本身不缓存注册数据：每次查询都问这一次运行的原版注册表，
     * 所以跨运行复用同一个实例不会读到上一次的账面。
     */
    public static ForgeRegistryHandle of(String registryName) {
        Objects.requireNonNull(registryName, "registryName");
        return CANONICAL.computeIfAbsent(registryName, ForgeRegistryHandle::new);
    }

    /** 本次运行里已经发出去的句柄（供注册表管理器按需补齐，不新造实例）。 */
    public static java.util.Set<ForgeRegistryHandle> issued() {
        return java.util.Set.copyOf(CANONICAL.values());
    }
}
