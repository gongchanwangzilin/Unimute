package dev.unimute.host.shims;

import dev.unimute.host.RegistryBridge;
import java.util.Objects;
import net.minecraft.class_2960;
import net.minecraftforge.registries.IForgeRegistry;

/**
 * 一张注册表的句柄：{@code ForgeRegistries.ITEMS} 这类静态字段拿到的就是它。
 *
 * <p><b>为什么它是一个「自报名字」的句柄</b>：宿主的落地台账（{@code RegistryBridge}）用
 * {@code getRegistryName()} 问一个注册表实例「你是哪张表」，然后按这个名字去原版注册表里找。
 * 所以这个类的方法名不是随手起的——它正是那条判据要找的入口（{@code RegistryBridge.REGISTRY_NAME_METHOD}）。
 * 有了它，{@code DeferredRegister.create(ForgeRegistries.ITEMS, "mymod")} 走的就是真实落地路径，
 * 而不是「目标注册表识别不出来」的缺口。
 *
 * <p><b>上游语义与我们的边界</b>
 * <ul>
 *   <li>{@code register(String, T)}：上游是立即注册。我们把它转成同一条延迟落地路径
 *       （{@code RegistryBridge.deferred}），落地结果同样逐条进报告——语义差别只在「立即/随总线」，
 *       而我们有总线之前只能走后者。这条差别写在 {@link #register} 的注释里，不藏。</li>
 *   <li>{@code getValue}/{@code getKey}：**真值**，来自这一次运行的原版注册表
 *       （{@code RegistryBridge} 按表自身的注册键定位，与落地共用同一份索引）。
 *       表里没有这一条时按上游语义给 {@code null}；表本身缺失或宿主还没挂上则带码抛——
 *       那两种情形下的 {@code null} 会把我们的视野缺失算成模组数据缺失。</li>
 * </ul>
 */
public final class ForgeRegistryHandle implements IForgeRegistry<Object> {

    private final String registryName;

    private ForgeRegistryHandle(String registryName) {
        this.registryName = Objects.requireNonNull(registryName, "registryName");
    }

    /** 建一张表句柄；名字形如 {@code minecraft:item}。 */
    public static ForgeRegistryHandle of(String registryName) {
        return new ForgeRegistryHandle(registryName);
    }

    /**
     * 这张表的键（{@code minecraft:item}）。
     *
     * <p>方法名是契约：{@code RegistryBridge} 按这个名字问注册表实例的身份。
     */
    public String getRegistryName() {
        return registryName;
    }

    /**
     * 立即注册一个值。
     *
     * <p>上游在这里直接落进注册表。我们的落地要经过总线时机，所以转成延迟项：
     * {@code key} 是 {@code namespace:path}，供应者就是这个值本身。落地失败会带码进报告
     * （{@code DuplicateKey}/{@code NotBootstrapped} 一类），不会静默丢掉。
     */
    @Override
    public void register(String key, Object value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
        String namespace = namespaceOf(key);
        String path = pathOf(key);
        RegistryBridge.deferred(namespace, path, this, () -> value);
    }

    /**
     * 按标识符查这张表里的值。
     *
     * <p>真值来自**这一次运行的原版注册表**（{@code RegistryBridge.registryByName} 按表自身的注册键定位，
     * 与落地用的是同一份索引）。上游在这里找不到时返回 {@code null}，模组也照此判空——
     * 所以「表里没有这一条」给 {@code null} 是**真实答案**，不是我们的降级；
     * 只有「这张表本身不存在」或「宿主还没挂上」才带码抛，因为那两种情形下的 {@code null}
     * 会被模组读成「这个方块/物品不存在」，把 OUR 的视野缺失算成模组数据缺失。
     */
    @Override
    public Object getValue(class_2960 key) {
        Objects.requireNonNull(key, "key");
        return RegistryBridge.valueOf(registryName, key.method_12832(), key.method_12836()).orElse(null);
    }

    /** 按值反查标识符；值不在这张表里时给 {@code null}（上游同样如此）。缺失的两种情形见 {@link #getValue}。 */
    @Override
    public class_2960 getKey(Object value) {
        Objects.requireNonNull(value, "value");
        return RegistryBridge.keyOf(registryName, value).map(key -> (class_2960) key).orElse(null);
    }

    @Override
    public String toString() {
        return "ForgeRegistry[" + registryName + "]";
    }

    private static String namespaceOf(String key) {
        int colon = key.indexOf(':');
        if (colon <= 0) {
            throw new IllegalArgumentException("注册名必须是 namespace:path，收到: " + key);
        }
        return key.substring(0, colon);
    }

    private static String pathOf(String key) {
        int colon = key.indexOf(':');
        if (colon <= 0 || colon == key.length() - 1) {
            throw new IllegalArgumentException("注册名必须是 namespace:path，收到: " + key);
        }
        return key.substring(colon + 1);
    }
}
