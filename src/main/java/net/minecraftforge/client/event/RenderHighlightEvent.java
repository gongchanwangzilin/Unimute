package net.minecraftforge.client.event;

import net.minecraft.class_239;
import net.minecraft.class_3965;
import net.minecraft.class_3966;
import net.minecraft.class_4184;
import net.minecraft.class_4587;
import net.minecraft.class_4597;
import net.minecraft.class_761;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.RenderHighlightEvent}
 *
 * <p>选中高亮（准星指着的方块或实体的描边）画之前。原版类型名按运行期 intermediary 写法：
 * {@code LevelRenderer} = {@code class_761}、{@code Camera} = {@code class_4184}、
 * {@code HitResult} = {@code class_239}、{@code BlockHitResult} = {@code class_3965}、
 * {@code EntityHitResult} = {@code class_3966}、{@code PoseStack} = {@code class_4587}、
 * {@code MultiBufferSource} = {@code class_4597}。
 *
 * <p><b>可取消性</b>：{@code @Cancelable} 标在基类上（上游就是这么写的，注解沿父类链生效），
 * 所以 {@code Block} 与 {@code Entity} 两档都可取消——{@code Entity} 的 javadoc 写着「不可取消」，
 * 但注解在基类上，实际可取消。这里按<b>代码</b>落地并记下这处上游文档与实现的不一致，
 * 不要按文档把它改成不可取消（那会让模组的 {@code setCanceled(true)} 从「生效」变成抛异常）。
 *
 * <p><b>已实现</b>（成员名、描述符、嵌套层级、构造器可见性逐条对齐上游 47.4.28）：
 * {@code RenderHighlightEvent}（{@code getLevelRenderer()}/{@code getCamera()}/{@code getTarget()}/
 * {@code getPartialTick()}/{@code getPoseStack()}/{@code getMultiBufferSource()}）、
 * {@code Block}（协变 {@code getTarget()} 返回 {@code BlockHitResult}）、
 * {@code Entity}（协变 {@code getTarget()} 返回 {@code EntityHitResult}）。
 *
 * <p><b>未实现</b>：派发本身（派发点在宿主的选中高亮钩子里）。上游 47.4.28 没有别的嵌套类与成员。
 */
@Cancelable
public abstract class RenderHighlightEvent extends Event {

    private final class_761 levelRenderer;

    private final class_4184 camera;

    private final class_239 target;

    private final float partialTick;

    private final class_4587 poseStack;

    private final class_4597 multiBufferSource;

    protected RenderHighlightEvent(class_761 levelRenderer, class_4184 camera, class_239 target, float partialTick,
            class_4587 poseStack, class_4597 multiBufferSource) {
        this.levelRenderer = levelRenderer;
        this.camera = camera;
        this.target = target;
        this.partialTick = partialTick;
        this.poseStack = poseStack;
        this.multiBufferSource = multiBufferSource;
    }

    public class_761 getLevelRenderer() {
        return levelRenderer;
    }

    public class_4184 getCamera() {
        return camera;
    }

    /** 触发这次高亮的命中结果。 */
    public class_239 getTarget() {
        return target;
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

    /** 方块描边（可取消：取消掉就不画）。 */
    @Cancelable
    public static class Block extends RenderHighlightEvent {

        public Block(class_761 levelRenderer, class_4184 camera, class_3965 target, float partialTick,
                class_4587 poseStack, class_4597 bufferSource) {
            super(levelRenderer, camera, target, partialTick, poseStack, bufferSource);
        }

        /** 协变返回：直接给出 {@code BlockHitResult}，模组不必再强转。 */
        @Override
        public class_3965 getTarget() {
            return (class_3965) super.getTarget();
        }
    }

    /** 实体描边。 */
    public static class Entity extends RenderHighlightEvent {

        public Entity(class_761 levelRenderer, class_4184 camera, class_3966 target, float partialTick,
                class_4587 poseStack, class_4597 bufferSource) {
            super(levelRenderer, camera, target, partialTick, poseStack, bufferSource);
        }

        /** 协变返回：直接给出 {@code EntityHitResult}。 */
        @Override
        public class_3966 getTarget() {
            return (class_3966) super.getTarget();
        }
    }
}
