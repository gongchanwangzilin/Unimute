package net.minecraftforge.client.event;

import java.util.Objects;
import net.minecraft.class_1268;
import net.minecraft.class_1799;
import net.minecraft.class_4587;
import net.minecraft.class_4597;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;

/**
 * 画手（对标 Forge 1.20.1 / 47.4.28 的 {@code net.minecraftforge.client.event.RenderHandEvent}）。
 *
 * <p>语料里 {@code getPoseStack()} 7 次、{@code getSwingProgress()} 7 次：模组在第一人称里
 * 画自己的手臂/物品时会读这两个。八个访问器全部按上游 {@code javap} 的字段实现。
 *
 * <p><b>可取消（本轮补）</b>：上游类级 {@code RuntimeVisibleAnnotations} 里就是
 * {@code Lnet/minecraftforge/eventbus/api/Cancelable;}（{@code javap -v} 原文）。
 * 此前我们这一格是空的——后果不是「少一条能力」而是<b>崩</b>：模组在第一人称渲染里
 * 调 {@code event.setCanceled(true)} 想不画自己的手，会撞上 {@code Event#setCanceled} 的
 * {@code isCancelable()} 判据直接抛 {@code UnsupportedOperationException}，落在渲染循环里。
 */
@Cancelable
public class RenderHandEvent extends Event {

    private final class_1268 hand;

    private final class_4587 poseStack;

    private final class_4597 multiBufferSource;

    private final int packedLight;

    private final float partialTick;

    private final float interpolatedPitch;

    private final float swingProgress;

    private final float equipProgress;

    private final class_1799 itemStack;

    public RenderHandEvent(class_1268 hand, class_4587 poseStack, class_4597 multiBufferSource, int packedLight,
            float partialTick, float interpolatedPitch, float swingProgress, float equipProgress,
            class_1799 itemStack) {
        this.hand = Objects.requireNonNull(hand, "手");
        this.poseStack = Objects.requireNonNull(poseStack, "姿态栈");
        this.multiBufferSource = multiBufferSource;
        this.packedLight = packedLight;
        this.partialTick = partialTick;
        this.interpolatedPitch = interpolatedPitch;
        this.swingProgress = swingProgress;
        this.equipProgress = equipProgress;
        this.itemStack = itemStack;
    }

    public class_1268 getHand() {
        return hand;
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

    public float getPartialTick() {
        return partialTick;
    }

    public float getInterpolatedPitch() {
        return interpolatedPitch;
    }

    public float getSwingProgress() {
        return swingProgress;
    }

    public float getEquipProgress() {
        return equipProgress;
    }

    public class_1799 getItemStack() {
        return itemStack;
    }
}
