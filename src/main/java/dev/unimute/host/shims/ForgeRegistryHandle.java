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
 *   <li>{@code getValue}/{@code getKey}：需要「按标识符查已落地的注册表」，宿主目前没有这个查询口
 *       （落地点只回写 {@code RegistryObject} 句柄）。抛 {@link UnsupportedOperationException} 并说清原因，
 *       不返回 null 假装「没有这一条」。</li>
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

    /** 未实现：宿主没有「按标识符查已落地注册表」的查询口（见类注释）。 */
    @Override
    public Object getValue(class_2960 key) {
        throw new UnsupportedOperationException(
                "本加载器还没有「按标识符查注册表」的查询口：" + registryName + "#getValue(" + key + ") 无法执行"
                        + "（上游此时返回注册值或 null；我们返回 null 会被读成「这条不存在」）");
    }

    /** 未实现：同上，反查标识符需要同一个查询口。 */
    @Override
    public class_2960 getKey(Object value) {
        throw new UnsupportedOperationException(
                "本加载器还没有「按注册值反查标识符」的查询口：" + registryName + "#getKey(" + value + ") 无法执行");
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
