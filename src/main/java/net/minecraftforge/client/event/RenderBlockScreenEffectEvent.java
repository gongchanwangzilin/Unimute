package net.minecraftforge.client.event;

import net.minecraft.class_1657;
import net.minecraft.class_2338;
import net.minecraft.class_2680;
import net.minecraft.class_4587;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.RenderBlockScreenEffectEvent}
 *
 * <p>某块方块要往玩家视野上叠一层全屏覆盖层（着火、卡在方块里、水下）之前派发。
 * MC 类型按运行期 intermediary 名：{@code Player} = {@code class_1657}、{@code PoseStack} = {@code class_4587}、
 * {@code BlockState} = {@code class_2680}、{@code BlockPos} = {@code class_2338}。
 *
 * <p><b>注解归属照抄上游</b>：类上只有 {@code @Cancelable}，<b>没有</b> {@code @HasResult}。
 * 取消 = 这一层不画。
 *
 * <p><b>{@link OverlayType} 三个常量的名字与顺序照抄上游</b>（{@code FIRE}, {@code BLOCK}, {@code WATER}）：
 * 模组会 {@code switch} 它，枚举 switch 走 {@code switchMap}，序号变了分支就走错，
 * 而日志里一点痕迹都没有。上游它的三个内容是「着火 / 卡在实心方块里 / 水下」。
 *
 * <p><b>已实现</b>（成员名、描述符、构造器可见性逐条对齐上游 47.4.28 {@code javap}）：
 * 构造器 {@code (Player, PoseStack, OverlayType, BlockState, BlockPos)}
 * （上游标 {@code @ApiStatus.Internal}，本仓没有那个注解的依赖，可见性按上游的 {@code public} 保留）、
 * {@code getPlayer()}、{@code getPoseStack()}、{@code getOverlayType()}、{@code getBlockState()}、
 * {@code getBlockPos()}、嵌套枚举 {@link OverlayType}。
 *
 * <p><b>未实现</b>：派发本身（上游挂在 {@code GameRenderer#renderBlockScreenEffect} 那一处）。
 * 派发接上之前模组的监听器不会被调用，这里不伪造 {@code getBlockState()}/{@code getBlockPos()} 的值。
 */
@Cancelable
public class RenderBlockScreenEffectEvent extends Event {

    /** 覆盖层的种类（上游三个常量，顺序即 {@code javap} 输出顺序）。 */
    public enum OverlayType {
        /** 玩家着火的火焰覆盖层。 */
        FIRE,
        /** 玩家憋在实心方块里的窒息覆盖层。 */
        BLOCK,
        /** 玩家在水下的水下覆盖层。 */
        WATER
    }

    private final class_1657 player;

    private final class_4587 poseStack;

    private final OverlayType overlayType;

    private final class_2680 blockState;

    private final class_2338 blockPos;

    public RenderBlockScreenEffectEvent(class_1657 player, class_4587 poseStack, OverlayType type,
            class_2680 block, class_2338 blockPos) {
        this.player = player;
        this.poseStack = poseStack;
        this.overlayType = type;
        this.blockState = block;
        this.blockPos = blockPos;
    }

    /** 这层覆盖层要盖在谁身上。 */
    public class_1657 getPlayer() {
        return player;
    }

    /** 绘制用的姿态栈。 */
    public class_4587 getPoseStack() {
        return poseStack;
    }

    /** 覆盖层种类。 */
    public OverlayType getOverlayType() {
        return overlayType;
    }

    /** 覆盖层的来源方块状态。 */
    public class_2680 getBlockState() {
        return blockState;
    }

    /** 覆盖层的来源方块坐标。 */
    public class_2338 getBlockPos() {
        return blockPos;
    }
}
