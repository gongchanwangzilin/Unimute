package net.minecraftforge.client.event;

import java.util.Objects;
import java.util.Set;
import net.minecraft.class_2960;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * 模型相关事件（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.client.event.ModelEvent}）。
 *
 * <p>上游基类抽象、没有成员；子类各自带构造器与访问器。
 *
 * <p><b>已实现</b>：{@code RegisterAdditional}——构造器取 {@code Set<ResourceLocation>}、
 * {@code register(ResourceLocation)} 往同一张集合里加（上游语义就是「把 id 交进这张集合」，
 * 我们不做转存，也不去重到另一张表）。
 *
 * <p><b>本轮补齐</b>：{@code BakingCompleted} 的三个访问器与构造器。类型名两级反查过
 * （我们的 {@code libs/maps} 表：{@code ModelManager}→{@code net/minecraft/src/C_4535_}→{@code class_1092}、
 * {@code ModelBakery}→{@code C_4532_}→{@code class_1088}、{@code BakedModel}→{@code C_4528_}→{@code class_1087}），
 * 语义按上游字节码——三个字段原样存取，构造器不加校验、getter 直接返回字段。
 */
public abstract class ModelEvent extends Event {

    /** 附加模型：模组把自己的模型 id 交进来，让烘焙器一并处理。 */
    public static class RegisterAdditional extends ModelEvent implements IModBusEvent {

        private final Set<class_2960> models;

        public RegisterAdditional(Set<class_2960> models) {
            this.models = Objects.requireNonNull(models, "models");
        }

        public void register(class_2960 modelLocation) {
            models.add(Objects.requireNonNull(modelLocation, "modelLocation"));
        }
    }

    /**
     * 烘焙完成（烘焙结果已成表）。模组在这一档里读整张模型表做整体替换或统计。
     *
     * <p>上游成员与字节码一致：{@code (ModelManager, Map<ResourceLocation, BakedModel>, ModelBakery)} 三个字段
     * 原样存取；{@code getModels()} 返回**同一张表**（不复制）——复制会让模组在 {@code ModifyBakingResult} 之后
     * 读到的那份与这里不是同一个对象，而模组正是靠「同一张表」判断自己改没改到。
     */
    public static class BakingCompleted extends ModelEvent implements IModBusEvent {

        private final net.minecraft.class_1092 modelManager;

        private final java.util.Map<class_2960, net.minecraft.class_1087> models;

        private final net.minecraft.class_1088 modelBakery;

        public BakingCompleted(net.minecraft.class_1092 modelManager,
                java.util.Map<class_2960, net.minecraft.class_1087> models,
                net.minecraft.class_1088 modelBakery) {
            this.modelManager = modelManager;
            this.models = models;
            this.modelBakery = modelBakery;
        }

        /** 这一次烘焙用的模型管理器（模组从它拿别的模型的烘焙结果）。 */
        public net.minecraft.class_1092 getModelManager() {
            return modelManager;
        }

        /** 烘焙结果表（{@code ResourceLocation} → 烘焙后的模型）。 */
        public java.util.Map<class_2960, net.minecraft.class_1087> getModels() {
            return models;
        }

        /** 这一次的烘焙器。 */
        public net.minecraft.class_1088 getModelBakery() {
            return modelBakery;
        }
    }

    /**
     * 烘焙结果可以改（模组在这里替换自己的模型）。
     *
     * <p>语料里 {@code getModels()} 14 次、{@code getModelBakery()} 8 次：这是模组做「动态模型」的唯一入口，
     * 返回的 map 是真的可写——上游给的也是一张可改的 map，改它等于换掉烘焙结果。
     * 我们原样交出调用方传进来的那张表，不复制：复制会让模组的替换静默丢掉。
     */
    public static class ModifyBakingResult extends ModelEvent implements IModBusEvent {

        private final java.util.Map<class_2960, net.minecraft.class_1087> models;

        private final net.minecraft.class_1088 modelBakery;

        public ModifyBakingResult(java.util.Map<class_2960, net.minecraft.class_1087> models,
                net.minecraft.class_1088 modelBakery) {
            this.models = Objects.requireNonNull(models, "烘焙结果表");
            this.modelBakery = modelBakery;
        }

        /** 已烘焙的模型表（可写：改它就是换掉烘焙结果）。 */
        public java.util.Map<class_2960, net.minecraft.class_1087> getModels() {
            return models;
        }

        /** 这一次的烘焙器（模组用它加载额外的模型）。 */
        public net.minecraft.class_1088 getModelBakery() {
            return modelBakery;
        }
    }
}
