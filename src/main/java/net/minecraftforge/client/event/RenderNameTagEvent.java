package net.minecraftforge.client.event;

import net.minecraft.class_1297;
import net.minecraft.class_2561;
import net.minecraft.class_4587;
import net.minecraft.class_4597;
import net.minecraft.class_897;
import net.minecraftforge.event.entity.EntityEvent;
import net.minecraftforge.eventbus.api.Event.HasResult;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.RenderNameTagEvent}
 *
 * <p>实体渲染器要画头顶名牌之前派发。MC 类型按运行期 intermediary 名：
 * {@code EntityRenderer} = {@code class_897}（上游是 {@code EntityRenderer<?>}，这里同为通配）、
 * {@code Component} = {@code class_2561}、{@code PoseStack} = {@code class_4587}、
 * {@code MultiBufferSource} = {@code class_4597}、{@code Entity} = {@code class_1297}。
 *
 * <p><b>注解与继承照抄上游</b>：父类是 {@code net.minecraftforge.event.entity.EntityEvent}
 * （不是 {@code PlayerEvent}：按 {@code EntityEvent} 登记的监听器也要收到它，所以父类必须是真的那个），
 * 类上带 {@code @HasResult}、<b>不带</b> {@code @Cancelable}。三档结果的原意：
 * {@code ALLOW} 强制画、{@code DEFAULT} 走原版逻辑、{@code DENY} 不画。
 * 在不可取消的这类事件上标 {@code @Cancelable}，模组的 {@code setCanceled(true)} 就从上游的
 * {@code UnsupportedOperationException} 变成静默生效。
 *
 * <p><b>已实现</b>（成员名、描述符、构造器可见性逐条对齐上游 47.4.28 {@code javap}）：
 * 构造器 {@code (Entity, Component, EntityRenderer<?>, PoseStack, MultiBufferSource, int, float)}
 * （上游标 {@code @ApiStatus.Internal}，本仓没有那个注解的依赖，可见性按上游的 {@code public} 保留）、
 * {@code setContent(Component)}、{@code getContent()}、{@code getOriginalContent()}、
 * {@code getEntityRenderer()}、{@code getPoseStack()}、{@code getMultiBufferSource()}、
 * {@code getPackedLight()}、{@code getPartialTick()}，以及 {@code getEntity()}（继承自父类）。
 *
 * <p><b>正文可变而原文不可变</b>：构造器先把 {@code originalContent} 存成 final，再经
 * {@code setContent} 写进可变的 {@code nameplateContent}，所以 {@code getContent()} 读到的是监听器
 * 改过的那份、{@code getOriginalContent()} 始终是原版打算画的那份。上游对 {@code setContent} 不做判空，
 * 这里也不做——判空并静默保留旧值会让「模组显式置空」与上游分叉。
 *
 * <p><b>未实现</b>：派发本身（上游挂在 {@code EntityRenderer#renderNameTag} 的入口）。
 * 派发接上之前模组的监听器不会被调用，这里既不伪造结果也不提前置 {@code DENY}。
 */
@HasResult
public class RenderNameTagEvent extends EntityEvent {

    private class_2561 nameplateContent;

    private final class_2561 originalContent;

    private final class_897<?> entityRenderer;

    private final class_4587 poseStack;

    private final class_4597 multiBufferSource;

    private final int packedLight;

    private final float partialTick;

    public RenderNameTagEvent(class_1297 entity, class_2561 content, class_897<?> entityRenderer,
            class_4587 poseStack, class_4597 multiBufferSource, int packedLight, float partialTick) {
        super(entity);
        this.originalContent = content;
        this.setContent(this.originalContent);
        this.entityRenderer = entityRenderer;
        this.poseStack = poseStack;
        this.multiBufferSource = multiBufferSource;
        this.packedLight = packedLight;
        this.partialTick = partialTick;
    }

    /** 换成名牌上要画的新文本。 */
    public void setContent(class_2561 contents) {
        this.nameplateContent = contents;
    }

    /** 名牌上将要画的文本（事件没被 {@code DENY} 时才有意义）。 */
    public class_2561 getContent() {
        return this.nameplateContent;
    }

    /** 原版原本打算画的文本。 */
    public class_2561 getOriginalContent() {
        return this.originalContent;
    }

    /** 正在画这个名牌的实体渲染器。 */
    public class_897<?> getEntityRenderer() {
        return this.entityRenderer;
    }

    /** 绘制用的姿态栈。 */
    public class_4587 getPoseStack() {
        return this.poseStack;
    }

    /** 绘制缓冲区来源。 */
    public class_4597 getMultiBufferSource() {
        return this.multiBufferSource;
    }

    /** 打包（天空与方块）光照值。 */
    public int getPackedLight() {
        return this.packedLight;
    }

    /** 部分刻（帧间插值系数）。 */
    public float getPartialTick() {
        return this.partialTick;
    }
}
