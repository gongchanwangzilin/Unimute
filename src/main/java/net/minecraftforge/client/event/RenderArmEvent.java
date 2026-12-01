package net.minecraftforge.client.event;

import net.minecraft.class_1306;
import net.minecraft.class_4587;
import net.minecraft.class_4597;
import net.minecraft.class_742;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.RenderArmEvent}
 *
 * <p>机械移植自 {@code forge-1.20.1-47.4.28-sources.jar}：{@code @Cancelable} 在类上（不是子类上），
 * 五个访问器 {@code getArm()}/{@code getPoseStack()}/{@code getMultiBufferSource()}/{@code getPackedLight()}/
 * {@code getPlayer()} 与上游同名同描述符。MC 类型写 intermediary 名（{@code class_742} =
 * {@code AbstractClientPlayer}、{@code class_1306} = {@code HumanoidArm}）。
 *
 * <p><b>已实现</b>：构造器 {@code (PoseStack, MultiBufferSource, int, AbstractClientPlayer, HumanoidArm)}
 * 与全部五个访问器。 <b>未实现</b>：无成员缺项。
 *
 * <p>它与 {@code RenderHandEvent} 是**两个类**：上游 javadoc 说它「是 {@code RenderHandEvent} 的更定向版本」，
 * 但那只是语义上的关系——模组按类名登记监听器，合成一个类会让
 * {@code addListener(RenderArmEvent.class, …)} 永远收不到事件，而且屏幕上手臂照画。
 */
@Cancelable
public class RenderArmEvent extends Event {

    private final class_4587 poseStack;

    private final class_4597 multiBufferSource;

    private final int packedLight;

    private final class_742 player;

    private final class_1306 arm;

    public RenderArmEvent(class_4587 poseStack, class_4597 multiBufferSource, int packedLight,
            class_742 player, class_1306 arm) {
        this.poseStack = poseStack;
        this.multiBufferSource = multiBufferSource;
        this.packedLight = packedLight;
        this.player = player;
        this.arm = arm;
    }

    public class_1306 getArm() {
        return arm;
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

    public class_742 getPlayer() {
        return player;
    }
}
