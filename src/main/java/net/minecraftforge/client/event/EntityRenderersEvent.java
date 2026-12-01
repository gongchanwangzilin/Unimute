package net.minecraftforge.client.event;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import net.minecraft.class_1297;
import net.minecraft.class_1299;
import net.minecraft.class_1309;
import net.minecraft.class_1657;
import net.minecraft.class_2591;
import net.minecraft.class_5599;
import net.minecraft.class_5601;
import net.minecraft.class_5607;
import net.minecraft.class_5614;
import net.minecraft.class_5617;
import net.minecraft.class_897;
import net.minecraft.class_922;
import net.minecraft.class_583;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.EntityRenderersEvent}
 *
 * <p>客户端渲染器登记（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.client.event.EntityRenderersEvent}）。
 *
 * <p>语料里它只被用到一档：{@code EntityRenderersEvent.RegisterRenderers} 的两个登记方法
 * （{@code registerEntityRenderer} 35 次、{@code registerBlockEntityRenderer} 10 次），
 * 是每个带实体的模组在 {@code FMLClientSetupEvent} 里必走的一步。
 *
 * <p><b>已实现</b>：两条登记是真的写进本事件自己的表里，**重复登记同一类型立刻拒绝**——
 * 上游对重复登记也是抛（后到者为重会让先登记的渲染器静默消失，玩家看到的是「实体是个紫色方块」）。
 *
 * <p><b>未实现</b>：把这张表交给真正的渲染器分派（{@code EntityRenderers} / {@code BlockEntityRenderers}
 * 的注册表填充）。那一步在客户端装配里，本层还没有消费点；表留在这里，等装配接上时直接读它，
 * 不另建一份——同一件事只许有一个实现。
 *
 * <p><b>本轮补齐的两个上游嵌套类</b>（成员名/描述符照 {@code forge-1.20.1-47.4.28-sources.jar} 逐个核对）：
 * {@link RegisterLayerDefinitions}（{@code registerLayerDefinition} + 静态读口 {@code layerDefinitions()}）、
 * {@link AddLayers}（{@code getSkins}/{@code getPlayerSkin}/{@code getSkin}/{@code getEntityRenderer}/
 * {@code getRenderer}/{@code getEntityModels}/{@code getContext}）。
 * 上游还有一个 {@code CreateSkullModels}，本轮不在交付清单内，**未实现**——模组登记它时得到
 * {@code NoClassDefFoundError}，不是被我们静默忽略。
 */
public class EntityRenderersEvent extends Event implements IModBusEvent {

    protected EntityRenderersEvent() {}

    /** 登记实体与方块实体的渲染器工厂。 */
    public static class RegisterRenderers extends EntityRenderersEvent {

        private final Map<class_1299, class_5617> entityRenderers = new LinkedHashMap<>();

        private final Map<class_2591, class_5614> blockEntityRenderers = new LinkedHashMap<>();

        public RegisterRenderers() {}

        /** 给某种实体登记渲染器工厂。 */
        public <T extends net.minecraft.class_1297> void registerEntityRenderer(
                class_1299 type, class_5617 provider) {
            Objects.requireNonNull(type, "实体类型");
            Objects.requireNonNull(provider, "实体渲染器工厂");
            class_5617 previous = entityRenderers.putIfAbsent(type, provider);
            if (previous != null) {
                throw new IllegalStateException("CLIENT_RENDERER_DUPLICATE: 实体类型 " + type
                        + " 已经有渲染器工厂登记过（重复登记是模组冲突，不是可协调的降级场景）");
            }
        }

        /** 给某种方块实体登记渲染器工厂。 */
        public <T extends net.minecraft.class_2586> void registerBlockEntityRenderer(
                class_2591 type, class_5614 provider) {
            Objects.requireNonNull(type, "方块实体类型");
            Objects.requireNonNull(provider, "方块实体渲染器工厂");
            class_5614 previous = blockEntityRenderers.putIfAbsent(type, provider);
            if (previous != null) {
                throw new IllegalStateException("CLIENT_RENDERER_DUPLICATE: 方块实体类型 " + type
                        + " 已经有渲染器工厂登记过（重复登记是模组冲突）");
            }
        }

        /** 本次登记的实体渲染器工厂（装配点读它；返回只读视图，免得调用方以为能改）。 */
        public Map<class_1299, class_5617> entityRenderers() {
            return Map.copyOf(entityRenderers);
        }

        /** 本次登记的方块实体渲染器工厂。 */
        public Map<class_2591, class_5614> blockEntityRenderers() {
            return Map.copyOf(blockEntityRenderers);
        }
    }

    /**
     * 登记模型层定义（{@code ModelLayerLocation} → {@code LayerDefinition} 的工厂）。
     *
     * <p>上游这一档调用 {@code ForgeHooksClient.registerLayerDefinition(layerLocation, supplier)}，
     * 那个方法是**静态**的、把定义放进一张进程级表（客户端装配时整表塞进
     * {@code EntityModelSet}）。这里照同一形状做：表是静态的，{@link #layerDefinitions()} 是装配点的读口。
     * 登记写进本事件实例自己的表也行不通——事件每 fire 一次就是一个新实例，写到实例上等于登记完就丢。
     *
     * <p><b>重复登记同一层位置立刻拒绝</b>：上游 {@code Map#put} 是后到者覆盖，先登记的模型会**静默消失**，
     * 玩家看到的是「某个实体变成紫色方块 / 僵硬姿势」。重名登记是模组冲突，按项目口径显式拒绝而不是协调。
     */
    public static class RegisterLayerDefinitions extends EntityRenderersEvent {

        private static final Map<class_5601, Supplier<class_5607>> LAYER_DEFINITIONS = new LinkedHashMap<>();

        public RegisterLayerDefinitions() {}

        public void registerLayerDefinition(class_5601 layerLocation, Supplier<class_5607> supplier) {
            Objects.requireNonNull(layerLocation, "模型层位置");
            Objects.requireNonNull(supplier, "模型层定义工厂");
            Supplier<class_5607> previous = LAYER_DEFINITIONS.putIfAbsent(layerLocation, supplier);
            if (previous != null) {
                throw new IllegalStateException("CLIENT_LAYER_DEFINITION_DUPLICATE: 模型层 " + layerLocation
                        + " 已经有定义工厂登记过（重复登记会让先登记的那份静默消失）");
            }
        }

        /** 本次进程内登记的全部模型层定义（装配点读它；返回只读视图）。 */
        public static Map<class_5601, Supplier<class_5607>> layerDefinitions() {
            return Map.copyOf(LAYER_DEFINITIONS);
        }
    }

    /**
     * 在实体/玩家渲染器表建好之后，给既有渲染器追加模型层。
     *
     * <p>上游把三样东西递进来：实体→渲染器表、皮肤名→玩家渲染器表、渲染器工厂上下文。七个成员全部实现，
     * 都是对这两张表的**真读**：{@code getSkins()} 是皮肤名集合，{@code getPlayerSkin}/{@code getSkin}/
     * {@code getEntityRenderer}/{@code getRenderer} 查表，{@code getEntityModels()} 走
     * {@code context.method_32170()}（上游 {@code context.m_174027_()}，intermediary 名对着
     * {@code libs/minecraft-1.20.1-intermediary.jar} 的 {@code class_5617$class_5618} 成员表核过）。
     *
     * <p><b>查不到时返回 {@code null}，这是上游约定</b>：上游 javadoc 原文「the renderer, or {@code null}
     * if no renderer is registered for that entity type」，模组据此判空。这里既不加空守卫也不造默认值——
     * 返回一个假渲染器会让模组以为自己拿到了东西，然后在别的类上崩。
     */
    public static class AddLayers extends EntityRenderersEvent {

        private final Map<class_1299<?>, class_897<?>> renderers;

        private final Map<String, class_897<? extends class_1657>> skinMap;

        private final class_5617.class_5618 context;

        public AddLayers(Map<class_1299<?>, class_897<?>> renderers,
                Map<String, class_897<? extends class_1657>> playerRenderers, class_5617.class_5618 context) {
            this.renderers = Objects.requireNonNull(renderers, "实体渲染器表");
            this.skinMap = Objects.requireNonNull(playerRenderers, "皮肤渲染器表");
            this.context = Objects.requireNonNull(context, "渲染器工厂上下文");
        }

        public Set<String> getSkins() {
            return Collections.unmodifiableSet(new LinkedHashSet<>(skinMap.keySet()));
        }

        @SuppressWarnings("unchecked")
        public <R extends class_897<? extends class_1657>> R getPlayerSkin(String skinName) {
            return (R) skinMap.get(skinName);
        }

        /** 上游已标 {@code @Deprecated}（返回类型从 {@code LivingEntityRenderer} 放宽到 {@code EntityRenderer}）。 */
        @Deprecated
        @SuppressWarnings("unchecked")
        public <R extends class_922<? extends class_1657, ? extends class_583<? extends class_1657>>> R getSkin(
                String skinName) {
            class_897<? extends class_1657> renderer = skinMap.get(skinName);
            if (renderer instanceof class_922<?, ?> livingRenderer) {
                return (R) livingRenderer;
            }
            return null;
        }

        @SuppressWarnings("unchecked")
        public <T extends class_1297, R extends class_897<T>> R getEntityRenderer(class_1299<? extends T> entityType) {
            return (R) renderers.get(entityType);
        }

        /** 上游已标 {@code @Deprecated}（返回类型从 {@code LivingEntityRenderer} 放宽到 {@code EntityRenderer}）。 */
        @Deprecated
        @SuppressWarnings("unchecked")
        public <T extends class_1309, R extends class_922<T, ? extends class_583<T>>> R getRenderer(
                class_1299<? extends T> entityType) {
            class_897<?> renderer = renderers.get(entityType);
            if (renderer instanceof class_922<?, ?> livingRenderer) {
                return (R) livingRenderer;
            }
            return null;
        }

        public class_5599 getEntityModels() {
            return context.method_32170();
        }

        public class_5617.class_5618 getContext() {
            return context;
        }
    }
}
