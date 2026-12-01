package net.minecraftforge.client.event;

import net.minecraft.class_1309;
import net.minecraft.class_4587;
import net.minecraft.class_4597;
import net.minecraft.class_583;
import net.minecraft.class_922;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.RenderLivingEvent}
 *
 * <p>机械移植自 {@code forge-1.20.1-47.4.28-sources.jar}：泛型参数 {@code <T extends LivingEntity,
 * M extends EntityModel<T>>} 原样保留（上游类注释特意说明「带了泛型参数但它不是 {@code GenericEvent}」，
 * 模组按普通监听器登记，所以我们既不能改成 {@code GenericEvent}，也不能抹掉类型参数——抹掉之后
 * {@code getRenderer()} 的返回类型变成裸 {@code class_922}，读到它当 {@code LivingEntityRenderer<T,M>}
 * 用的模组会在链接期对不上）。子类 {@code Pre} 带 {@code @Cancelable}、{@code Post} 不带。
 *
 * <p>MC 类型写 intermediary 名（{@code class_1309} = {@code LivingEntity}、{@code class_922} =
 * {@code LivingEntityRenderer}、{@code class_583} = {@code EntityModel}）。
 *
 * <p><b>已实现</b>：基类构造器 {@code (LivingEntity, LivingEntityRenderer, float, PoseStack,
 * MultiBufferSource, int)} 与六个访问器；{@code Pre} / {@code Post} 的构造器与可取消性。
 * <b>未实现</b>：无成员缺项。
 */
public abstract class RenderLivingEvent<T extends class_1309, M extends class_583<T>> extends Event {

    private final class_1309 entity;

    private final class_922<T, M> renderer;

    private final float partialTick;

    private final class_4587 poseStack;

    private final class_4597 multiBufferSource;

    private final int packedLight;

    protected RenderLivingEvent(class_1309 entity, class_922<T, M> renderer, float partialTick,
            class_4587 poseStack, class_4597 multiBufferSource, int packedLight) {
        this.entity = entity;
        this.renderer = renderer;
        this.partialTick = partialTick;
        this.poseStack = poseStack;
        this.multiBufferSource = multiBufferSource;
        this.packedLight = packedLight;
    }

    public class_1309 getEntity() {
        return entity;
    }

    public class_922<T, M> getRenderer() {
        return renderer;
    }

    public float getPartialTick() {
        return partialTick;
    }

    public class_4587 getPoseStack() {
        return poseStack;
    }

    public class_4597 getMultiBufferSource() {
        return multiBufferSource;
    }

    public int getPackedLight() {
        return packedLight;
    }

    /** 生物被画之前；可取消（取消则不画该生物，对应的 {@code Post} 不触发）。 */
    @Cancelable
    public static class Pre<T extends class_1309, M extends class_583<T>> extends RenderLivingEvent<T, M> {

        public Pre(class_1309 entity, class_922<T, M> renderer, float partialTick, class_4587 poseStack,
                class_4597 multiBufferSource, int packedLight) {
            super(entity, renderer, partialTick, poseStack, multiBufferSource, packedLight);
        }
    }

    /** 生物被画之后（仅当对应的 {@code Pre} 没被取消）。不可取消。 */
    public static class Post<T extends class_1309, M extends class_583<T>> extends RenderLivingEvent<T, M> {

        public Post(class_1309 entity, class_922<T, M> renderer, float partialTick, class_4587 poseStack,
                class_4597 multiBufferSource, int packedLight) {
            super(entity, renderer, partialTick, poseStack, multiBufferSource, packedLight);
        }
    }
}
