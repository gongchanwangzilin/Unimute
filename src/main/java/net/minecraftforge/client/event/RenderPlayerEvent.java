package net.minecraftforge.client.event;

import net.minecraft.class_1007;
import net.minecraft.class_1657;
import net.minecraft.class_4587;
import net.minecraft.class_4597;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.Cancelable;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.RenderPlayerEvent}
 *
 * <p>机械移植自 {@code forge-1.20.1-47.4.28-sources.jar}：基类抽象、继承
 * {@code net.minecraftforge.event.entity.player.PlayerEvent}（事件总线上按 {@code PlayerEvent} 登记者
 * 也要收到它，所以父类必须是真的那个），子类 {@code Pre} 带 {@code @Cancelable}、{@code Post} 不带。
 * MC 类型写 intermediary 名（{@code class_1007} = {@code PlayerRenderer}、{@code class_4587} =
 * {@code PoseStack}、{@code class_4597} = {@code MultiBufferSource}）。
 *
 * <p><b>已实现</b>：基类构造器 {@code (Player, PlayerRenderer, float, PoseStack, MultiBufferSource, int)} 与
 * 五个访问器 {@code getRenderer()}/{@code getPartialTick()}/{@code getPoseStack()}/{@code getMultiBufferSource()}/
 * {@code getPackedLight()}；{@code Pre} 与 {@code Post} 的构造器与可取消性。
 * <b>未实现</b>：无成员缺项。
 *
 * <p><b>可取消性照抄上游</b>：只有 {@code Pre} 可取消（取消则不画玩家，且对应的 {@code Post} 不再触发）。
 * 给 {@code Post} 也标上会让模组的 {@code setCanceled(false)} 从「上游会抛」变成静默成功。
 */
public abstract class RenderPlayerEvent extends PlayerEvent {

    private final class_1007 renderer;

    private final float partialTick;

    private final class_4587 poseStack;

    private final class_4597 multiBufferSource;

    private final int packedLight;

    protected RenderPlayerEvent(class_1657 player, class_1007 renderer, float partialTick, class_4587 poseStack,
            class_4597 multiBufferSource, int packedLight) {
        super(player);
        this.renderer = renderer;
        this.partialTick = partialTick;
        this.poseStack = poseStack;
        this.multiBufferSource = multiBufferSource;
        this.packedLight = packedLight;
    }

    public class_1007 getRenderer() {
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

    /** 玩家被画之前；可取消（取消则不画玩家，{@code Post} 也不触发）。 */
    @Cancelable
    public static class Pre extends RenderPlayerEvent {

        public Pre(class_1657 player, class_1007 renderer, float partialTick, class_4587 poseStack,
                class_4597 multiBufferSource, int packedLight) {
            super(player, renderer, partialTick, poseStack, multiBufferSource, packedLight);
        }
    }

    /** 玩家被画之后（仅当对应的 {@code Pre} 没被取消）。不可取消。 */
    public static class Post extends RenderPlayerEvent {

        public Post(class_1657 player, class_1007 renderer, float partialTick, class_4587 poseStack,
                class_4597 multiBufferSource, int packedLight) {
            super(player, renderer, partialTick, poseStack, multiBufferSource, packedLight);
        }
    }
}
