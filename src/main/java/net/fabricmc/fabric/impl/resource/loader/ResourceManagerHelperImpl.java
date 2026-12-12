package net.fabricmc.fabric.impl.resource.loader;

import java.util.EnumMap;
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
 * 上游 {@code fabric-resource-loader-v0 0.11.10+1802ada577}（Minecraft 1.20.1）的
 * {@code net.fabricmc.fabric.impl.resource.loader.ResourceManagerHelperImpl}——
 * {@link ResourceManagerHelper} 的落地类。
 *
 * <p><b>为什么这个类由我们写</b>：上游接口的 {@code get} 与四个 {@code registerBuiltinResourcePack}
 * 都委托到这个名字（{@code javap -p -c} 里是 {@code invokestatic ResourceManagerHelperImpl.get /
 * ResourceManagerHelperImpl.registerBuiltinResourcePack}）。接口的下放到这里，公开面就只剩上游那七个成员，
 * 与上游的「接口 + impl」分层一致；模组不会引用 {@code impl} 包。
 *
 * <h2>做到了什么、没做到什么</h2>
 *
 * <ul>
 *   <li>{@link #get(class_3264)}——<b>已实现</b>：同一资源类型返回同一个实例（上游按类型各持一个）。
 *       取助手是合法操作，不抛。</li>
 *   <li>{@link #registerReloadListener}——<b>按缺口码拒绝</b>。上游把它转给
 *       {@code ResourceManagerHelperImpl#registerReloadListener}，最终由
 *       {@code ResourceManagerHelperImpl} 持有的列表在重载时被逐个调用。
 *       我们缺的正是「重载派发链」：宿主没有一条把模组监听器接进原版 {@code class_3302}
 *       重载管线的地方。所以这里既不返回、也不静默登记——登记成功而永远不被调用，
 *       会让模组以为自己有重载逻辑，玩家看到的是「配置改了不生效」，而日志里什么都没有。</li>
 *   <li>四个 {@code registerBuiltinResourcePack}——<b>按缺口码拒绝</b>。缺的是「内置资源包挂载」：
 *       把模组 jar 里的资源包目录做成原版 pack、按激活类型并入资源包列表。
 *       上游返回 {@code boolean}（是否登记成功），我们<b>不</b>返回 {@code false}——
 *       模组会把 {@code false} 读成「这个世界没有这个资源包」并继续走，那是一个假值。</li>
 * </ul>
 *
 * <p>缺口码 {@code SHIM_MEMBER_UNIMPLEMENTED} 同时进两处：{@code RegistryBridge} 的缺口台账
 * （启动摘要「本次加载我们放弃了什么」那一节读它）与抛出点的那一行异常。
 */
public final class ResourceManagerHelperImpl implements ResourceManagerHelper {

    /** 一个资源类型一个助手实例：与上游同形（上游也是按类型持有一个）。 */
    private static final Map<class_3264, ResourceManagerHelperImpl> BY_TYPE = new EnumMap<>(class_3264.class);

    /** 这个助手服务的资源类型：拒绝时写进消息，读日志的人第一眼就知道是服务端数据还是客户端资源。 */
    private final class_3264 type;

    private ResourceManagerHelperImpl(class_3264 type) {
        this.type = Objects.requireNonNull(type, "type");
    }

    /** 按资源类型取助手（上游同形：同一类型同一个实例）。 */
    public static ResourceManagerHelperImpl get(class_3264 type) {
        Objects.requireNonNull(type, "type");
        synchronized (BY_TYPE) {
            return BY_TYPE.computeIfAbsent(type, ResourceManagerHelperImpl::new);
        }
    }

    /**
     * <b>未实现</b>：缺「资源重载派发链」。
     *
     * <p>上游在这里把监听器收进本实例的列表，重载开始时由 Fabric 的实现类逐个调用。
     * 我们没有那条派发链，所以拒绝，并且把「缺哪一块」写在消息里。
     */
    @Override
    public void registerReloadListener(IdentifiableResourceReloadListener listener) {
        Objects.requireNonNull(listener, "listener");
        dev.unimute.host.RegistryBridge.shimMemberUnimplemented(
                "fabric",
                "ResourceManagerHelper#registerReloadListener",
                "资源重载派发链（把模组监听器接进原版 class_3302 的重载管线）");
        throw new UnsupportedOperationException(
                dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED
                        + " ResourceManagerHelper.registerReloadListener 需要一个资源重载派发链"
                        + "（把模组的 IdentifiableResourceReloadListener 接进原版 class_3302 的重载管线），"
                        + "宿主还没有这一块，因此这条成员不实现。resourceType=" + type
                        + " listener=" + listener.getClass().getName()
                        + " fabricId=" + listener.getFabricId()
                        + "。这里不返回「已登记」：登记了却永远不被调用，模组会以为自己的重载逻辑在工作。");
    }

    /** <b>未实现</b>：缺「内置资源包挂载」（上游 3 参重载，显示名取标识符的 path）。 */
    public static boolean registerBuiltinResourcePack(class_2960 id, ModContainer container,
            ResourcePackActivationType activationType) {
        throw builtinPackUnimplemented(
                "ResourceManagerHelper#registerBuiltinResourcePack(Identifier, ModContainer, ResourcePackActivationType)",
                id, container, activationType);
    }

    /** <b>未实现</b>：同 3 参重载，显示名是模组给的原版文本组件。 */
    public static boolean registerBuiltinResourcePack(class_2960 id, ModContainer container,
            class_2561 displayName, ResourcePackActivationType activationType) {
        throw builtinPackUnimplemented(
                "ResourceManagerHelper#registerBuiltinResourcePack(Identifier, ModContainer, Text, ResourcePackActivationType)",
                id, container, activationType);
    }

    /** <b>未实现</b>：同 3 参重载，显示名按翻译键解析（上游走 {@code Text.translatable}）。 */
    public static boolean registerBuiltinResourcePack(class_2960 id, ModContainer container, String displayNameKey,
            ResourcePackActivationType activationType) {
        throw builtinPackUnimplemented(
                "ResourceManagerHelper#registerBuiltinResourcePack(Identifier, ModContainer, String, ResourcePackActivationType)",
                id, container, activationType);
    }

    /** <b>未实现</b>：上游已弃用的旧重载（{@code boolean} = 默认启用）。 */
    public static boolean registerBuiltinResourcePack(class_2960 id, String displayName, ModContainer container,
            boolean enabledByDefault) {
        throw builtinPackUnimplemented(
                "ResourceManagerHelper#registerBuiltinResourcePack(Identifier, String, ModContainer, boolean)",
                id, container, enabledByDefault ? ResourcePackActivationType.DEFAULT_ENABLED
                        : ResourcePackActivationType.NORMAL);
    }

    /**
     * 四个重载共用的拒绝路径：先记台账（同一个码、点名缺的那块能力），再抛出给调用点。
     *
     * <p>四条方法各写一遍抛出语句容易漂移成四套措辞，所以文本只在这里拼一次。
     */
    private static UnsupportedOperationException builtinPackUnimplemented(String member, class_2960 id,
            ModContainer container, ResourcePackActivationType activationType) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(container, "container");
        dev.unimute.host.RegistryBridge.shimMemberUnimplemented(
                "fabric", member, "内置资源包挂载（把模组 jar 里的资源包并入原版资源包列表）");
        return new UnsupportedOperationException(
                dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED
                        + " " + member + " 需要内置资源包挂载能力"
                        + "（把模组 jar 里的资源包目录做成原版 pack、按激活类型并入资源包列表），"
                        + "宿主还没有这一块，因此这条重载不实现。packId=" + id
                        + " mod=" + container.getMetadata().getId()
                        + " activation=" + activationType
                        + "。这里不返回 false：模组会把 false 读成「这个世界没有这个资源包」并继续走，那是假值。");
    }
}
