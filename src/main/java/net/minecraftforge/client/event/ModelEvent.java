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
 * <p><b>未实现</b>：{@code BakingCompleted} 只声明类型、不声明成员——它的三个访问器要
 * {@code ModelManager}/{@code ModelBakery}/{@code BakedModel}，这三个名字我们还没核对过；
 * 按项目口径，没核过的类型名不许写进垫片。模组调它们会得到 {@code NoSuchMethodError}，不是假值。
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

    /** 烘焙完成。只提供类型身份（继承链与监听器签名需要它），成员见类注释。 */
    public static class BakingCompleted extends ModelEvent implements IModBusEvent {}
}
