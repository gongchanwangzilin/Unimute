package net.fabricmc.fabric.api.resource;

import net.fabricmc.fabric.shim.resource.ShimResourceRegistry;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.class_2561;
import net.minecraft.class_2960;
import net.minecraft.class_3264;

/**
 * 上游 {@code fabric-resource-loader-v0 0.92.2}（Minecraft 1.20.1）的 {@code ResourceManagerHelper}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>公开面逐字取自 {@code javap -p -s}：两个实例方法（{@code addReloadListener} 是
 * {@code registerReloadListener} 的默认别名）、{@code get(class_3264)} 与四个
 * {@code registerBuiltinResourcePack} 重载。七个成员的描述符与上游逐条相同，包括重载之间的参数顺序差
 * （第三个重载的描述是 {@link String}，第四个重载的第二个参数是包根目录而第三个是 {@link ModContainer}）——
 * 那几个顺序看着像笔误，但字节码里就是那样，改「顺」了模组会 {@code NoSuchMethodError}。
 *
 * <h2>行为</h2>
 *
 * <p>{@code get(type)} 按资源类型返回登记入口；{@code registerReloadListener} 把监听器放进该类型的表。
 * 内建资源包按 id 去重：同一个 id 第二次登记返回 {@code false} 且不改动已有条目。
 * 上游返回的是「这个包装上了吗」，我们把「装上了」定义成「进了我们的登记表」——
 * 因为宿主现在还没有把这张表变成资源包列表的消费方（见{@code ShimResourceRegistry}的说明）。
 *
 * <h2>与上游的差异</h2>
 *
 * <ul>
 *   <li><b>B（视野）</b>：上游的 {@code registerBuiltinResourcePack} 直接构造它自己的
 *       {@code ModResourcePack} 并插进原版的资源包列表，所以返回值意味着「玩家下次打开列表就能看到」。
 *       我们只把它记进自己的表，玩家的列表里<b>还看不到</b>——宿主的资源包来源还没接上这一步。
 *       返回值因此只表示「登记成功」，不表示「已生效」。这一条进启动摘要的缺口栏。</li>
 *   <li><b>B（视野）</b>：{@code registerReloadListener} 登记了但一次都不会被调用，原因同上
 *       （重新加载的派发点还没接）。</li>
 *   <li>三个参数化重载生成描述文案的方式：上游字节码里能看到的只有 {@code "resourcepacks/" + 路径}
 *       这一段（{@code makeConcatWithConstants} 的配方 {@code "resourcepacks/\u0001"}）。
 *       我们按同一段拼包根目录，描述走 {@code class_2561.method_43470} 的翻译键；
 *       具体键值在它的内部实现里，不在公开面上，所以这一处<b>只影响显示文本</b>，
 *       不影响包是否被接受。不猜更多。</li>
 *   <li>入参非空校验放在我们这一侧（上游没有）：{@code null} 的监听器或包 id 在任何使用点都会炸，
 *       早炸的那一处更靠近写错的地方。</li>
 * </ul>
 */
public interface ResourceManagerHelper {

    /** 旧名，等价于 {@link #registerReloadListener}。 */
    default void addReloadListener(IdentifiableResourceReloadListener listener) {
        registerReloadListener(listener);
    }

    /** 登记一个重新加载监听器；真正执行由宿主的重新加载流程负责。 */
    void registerReloadListener(IdentifiableResourceReloadListener listener);

    /** 取某个资源类型（客户端 / 服务端）的登记入口。 */
    static ResourceManagerHelper get(class_3264 type) {
        return ShimResourceRegistry.helperFor(type);
    }

    /**
     * 登记一个内建资源包，名字用上游同样的方式从包 id 推出。
     *
     * @param id 包标识
     * @param mod 声明它的模组
     * @param activation 激活方式
     * @return 是否新登记（同一个 id 第二次登记返回 {@code false}）
     */
    static boolean registerBuiltinResourcePack(
            class_2960 id, ModContainer mod, ResourcePackActivationType activation) {
        return registerBuiltinResourcePack(id, mod, class_2561.method_43470(packRoot(id)), activation);
    }

    /**
     * 登记一个内建资源包，名字由调用方给。
     *
     * @param id 包标识
     * @param mod 声明它的模组
     * @param description 资源包列表里显示的名字
     * @param activation 激活方式
     * @return 是否新登记
     */
    static boolean registerBuiltinResourcePack(
            class_2960 id, ModContainer mod, class_2561 description, ResourcePackActivationType activation) {
        return ShimResourceRegistry.addBuiltinPack(
                new ShimResourceRegistry.BuiltinPack(id, packRoot(id), mod, description, activation));
    }

    /**
     * 登记一个内建资源包，名字是一段字面量。
     *
     * @param id 包标识
     * @param mod 声明它的模组
     * @param description 资源包列表里显示的名字（字面量）
     * @param activation 激活方式
     * @return 是否新登记
     */
    static boolean registerBuiltinResourcePack(
            class_2960 id, ModContainer mod, String description, ResourcePackActivationType activation) {
        return registerBuiltinResourcePack(id, mod, class_2561.method_30163(description), activation);
    }

    /**
     * 旧签名：包根目录与「是否默认启用」由调用方直接给。
     *
     * @param id 包标识
     * @param packRoot 包在模组里的根目录
     * @param mod 声明它的模组
     * @param enabledByDefault 是否默认启用
     * @return 是否新登记
     */
    static boolean registerBuiltinResourcePack(
            class_2960 id, String packRoot, ModContainer mod, boolean enabledByDefault) {
        ResourcePackActivationType activation =
                enabledByDefault ? ResourcePackActivationType.DEFAULT_ENABLED : ResourcePackActivationType.NORMAL;
        return ShimResourceRegistry.addBuiltinPack(
                new ShimResourceRegistry.BuiltinPack(
                        id, packRoot, mod, class_2561.method_43470(packRoot), activation));
    }

    /** 包在模组制品里的根目录：上游字节码里拼的是 {@code "resourcepacks/" + 路径}。 */
    private static String packRoot(class_2960 id) {
        java.util.Objects.requireNonNull(id, "id");
        return "resourcepacks/" + id.method_12832();
    }
}
