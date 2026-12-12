package net.fabricmc.fabric.api.resource;

import java.util.Objects;
import net.fabricmc.fabric.impl.resource.loader.ResourceManagerHelperImpl;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.class_2561;
import net.minecraft.class_2960;
import net.minecraft.class_3264;

/**
 * 上游 {@code fabric-resource-loader-v0 0.11.10+1802ada577}（Minecraft 1.20.1）的
 * {@code ResourceManagerHelper}。
 *
 * <p><b>依据</b>：{@code fabric-resource-loader-v0-0.11.10+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}：{@code interface}，七个成员——{@code addReloadListener}（默认）、
 * {@code registerReloadListener}（抽象）、{@code static get(ResourceType)}，以及四个
 * {@code static registerBuiltinResourcePack} 重载。
 *
 * <h2>对齐情况（逐成员，不合并成一句）</h2>
 *
 * <ul>
 *   <li>{@link #addReloadListener(IdentifiableResourceReloadListener)}——<b>已实现</b>：
 *       上游字节码就是转发到 {@code registerReloadListener}，这里照抄。</li>
 *   <li>{@link #registerReloadListener(IdentifiableResourceReloadListener)}——
 *       <b>声明为抽象（上游原样），我们交出的实现按缺口码拒绝</b>，见
 *       {@link ResourceManagerHelperImpl#registerReloadListener}。缺的是「资源重载派发链」：
 *       宿主没有把模组监听器接进原版 {@code class_3302} 的重载管线。
 *       这条不许返回「已登记」：登记成功而永远不被调用，是模组最看不见的一种坏。</li>
 *   <li>{@link #get(class_3264)}——<b>已实现</b>：按资源类型返回同一个助手实例
 *       （上游委托 {@code ResourceManagerHelperImpl.get}，我们同一个 FQN、同一个语义）。
 *       它<b>不抛</b>：取助手是合法操作，缺的能力在「登记」那一条上，抛在这里会把一个
 *       「取值」错误地报成「取值失败」。</li>
 *   <li>四个 {@code registerBuiltinResourcePack}——<b>全部按缺口码拒绝</b>：缺的是「内置资源包挂载」
 *       （把模组 jar 里的资源包目录做成原版 pack、按激活类型并入资源包列表）。
 *       返回 {@code false} 会被模组读成「这个世界没有这个资源包」，所以我们抛，不返回假值。</li>
 * </ul>
 *
 * <h2>调用方</h2>
 *
 * <p>只由模组字节码经反射/注入消费；仓内产品代码直接调用它是缺陷（那等于我们替模组登记了重载器）。
 * 宿主的静态扫描仍然会把模组字节里的 {@code ResourceManagerHelper.get(...).registerReloadListener(...)}
 * 认出来并记一条客户端注册点（{@code ClientHook.RESOURCE_RELOAD}）——扫描与运行期调用是两件事，
 * 扫描记的是「模组声明了」，不是「这个重载器真的会跑」。
 */
public interface ResourceManagerHelper {

    /**
     * 登记一个重载监听器（上游已弃用的别名，字节码就是转发）。
     *
     * @deprecated 上游同样标了弃用，改用 {@link #registerReloadListener}
     */
    @Deprecated
    default void addReloadListener(IdentifiableResourceReloadListener listener) {
        registerReloadListener(listener);
    }

    /**
     * 把一个可标识的重载监听器接进重载管线。
     *
     * <p>上游是抽象成员；我们交出的实现在这里按 {@code SHIM_MEMBER_UNIMPLEMENTED} 拒绝，
     * 理由见类说明。
     */
    void registerReloadListener(IdentifiableResourceReloadListener listener);

    /** 取某个资源类型的助手实例（同一类型返回同一个实例，上游同形）。 */
    static ResourceManagerHelper get(class_3264 type) {
        Objects.requireNonNull(type, "type");
        return ResourceManagerHelperImpl.get(type);
    }

    /** 挂一个内置资源包。<b>未实现</b>：见类说明第四条。 */
    static boolean registerBuiltinResourcePack(class_2960 id, ModContainer container,
            ResourcePackActivationType activationType) {
        return ResourceManagerHelperImpl.registerBuiltinResourcePack(id, container, activationType);
    }

    /** 挂一个内置资源包（带显示名）。<b>未实现</b>：同 {@link #registerBuiltinResourcePack(class_2960, ModContainer, ResourcePackActivationType)}。 */
    static boolean registerBuiltinResourcePack(class_2960 id, ModContainer container, class_2561 displayName,
            ResourcePackActivationType activationType) {
        return ResourceManagerHelperImpl.registerBuiltinResourcePack(id, container, displayName, activationType);
    }

    /** 挂一个内置资源包（显示名按翻译键解析）。<b>未实现</b>：同第一条。 */
    static boolean registerBuiltinResourcePack(class_2960 id, ModContainer container, String displayNameKey,
            ResourcePackActivationType activationType) {
        return ResourceManagerHelperImpl.registerBuiltinResourcePack(id, container, displayNameKey, activationType);
    }

    /** 上游已弃用的旧重载（boolean = 默认启用）。<b>未实现</b>：同第一条，且同样不许返回假值。 */
    @Deprecated
    static boolean registerBuiltinResourcePack(class_2960 id, String displayName, ModContainer container,
            boolean enabledByDefault) {
        return ResourceManagerHelperImpl.registerBuiltinResourcePack(id, displayName, container, enabledByDefault);
    }
}
