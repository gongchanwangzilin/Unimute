package net.fabricmc.fabric.shim.resource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.fabricmc.fabric.api.resource.IdentifiableResourceReloadListener;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.ResourcePackActivationType;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.class_2561;
import net.minecraft.class_2960;
import net.minecraft.class_3264;

/**
 * 我们自己的登记表：{@code ResourceManagerHelper} 的公开面只是入口，状态放在这里。
 *
 * <p><b>这不是上游 API</b>——上游把同样的状态放在 {@code fabric.impl} 包里，那个包名是它的内部实现，
 * 我们不复制它的类名，也不让模组看到这一层（模组只接触 {@link ResourceManagerHelper}）。
 *
 * <h2>谁读它</h2>
 *
 * <p>目前的答案是<b>还没有人</b>：宿主的资源重新加载与内建资源包列表都还没有接上这一步。
 * 所以这里的东西是「收得下、排不出」——登记不会丢，但一次都不会生效。这是我们这一侧的缺口，
 * 必须在启动摘要的「本次加载我们放弃了什么」里出现，不许记成模组的声明有问题。
 *
 * <p>把接口留在这里（而不是藏进私有字段）是为了让消费方出现时不必改公开面：宿主取
 * {@link #reloadListeners} / {@link #builtinPacks} 即可，读到的顺序就是登记顺序。
 */
public final class ShimResourceRegistry {

    /**
     * 一个已登记的内建资源包。
     *
     * @param id 包标识（模组给的那个）
     * @param packRoot 包在模组制品里的根目录，形如 {@code resourcepacks/<path>}
     * @param mod 声明它的模组（宿主需要它才能在模组 jar 里找到这个目录）
     * @param description 资源包列表里显示的名字
     * @param activation 激活方式
     */
    public record BuiltinPack(
            class_2960 id,
            String packRoot,
            ModContainer mod,
            class_2561 description,
            ResourcePackActivationType activation) {

        public BuiltinPack {
            id = Objects.requireNonNull(id, "id");
            packRoot = Objects.requireNonNull(packRoot, "packRoot");
            mod = Objects.requireNonNull(mod, "mod");
            description = Objects.requireNonNull(description, "description");
            activation = Objects.requireNonNull(activation, "activation");
        }
    }

    private static final Map<class_3264, List<IdentifiableResourceReloadListener>> LISTENERS =
            new EnumMap<>(class_3264.class);
    private static final Map<class_3264, ResourceManagerHelper> HELPERS = new EnumMap<>(class_3264.class);
    private static final List<BuiltinPack> BUILTIN_PACKS = new ArrayList<>();

    static {
        for (class_3264 type : class_3264.values()) {
            LISTENERS.put(type, Collections.synchronizedList(new ArrayList<>()));
        }
    }

    private ShimResourceRegistry() {
    }

    /** 某个资源类型（客户端/服务端）的登记入口。同一个类型恒返回同一个实例。 */
    public static synchronized ResourceManagerHelper helperFor(class_3264 type) {
        Objects.requireNonNull(type, "type");
        return HELPERS.computeIfAbsent(type, ShimResourceRegistry::newHelper);
    }

    /** 某个资源类型下已登记的重新加载监听器，按登记顺序。 */
    public static List<IdentifiableResourceReloadListener> reloadListeners(class_3264 type) {
        Objects.requireNonNull(type, "type");
        List<IdentifiableResourceReloadListener> listeners = LISTENERS.get(type);
        synchronized (listeners) {
            return List.copyOf(listeners);
        }
    }

    /** 已登记的内建资源包，按登记顺序。 */
    public static synchronized List<BuiltinPack> builtinPacks() {
        return List.copyOf(BUILTIN_PACKS);
    }

    /** 登记一个内建资源包；同一个 id 已经登记过时返回 {@code false} 且不改动已有条目。 */
    public static synchronized boolean addBuiltinPack(BuiltinPack pack) {
        Objects.requireNonNull(pack, "pack");
        for (BuiltinPack existing : BUILTIN_PACKS) {
            if (existing.id().equals(pack.id())) {
                return false;
            }
        }
        BUILTIN_PACKS.add(pack);
        return true;
    }

    private static ResourceManagerHelper newHelper(class_3264 type) {
        return new Helper(type);
    }

    /** 只做登记：把监听器放进该类型的表里。排序与执行都不在这里。 */
    private static final class Helper implements ResourceManagerHelper {

        private final class_3264 type;

        private Helper(class_3264 type) {
            this.type = type;
        }

        @Override
        public void registerReloadListener(IdentifiableResourceReloadListener listener) {
            Objects.requireNonNull(listener, "listener");
            LISTENERS.get(type).add(listener);
        }
    }
}
