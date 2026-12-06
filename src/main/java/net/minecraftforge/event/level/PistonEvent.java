package net.minecraftforge.event.level;

import net.minecraft.class_1937;
import net.minecraft.class_2338;
import net.minecraft.class_2350;
import net.minecraft.class_2674;
import net.minecraftforge.eventbus.api.Cancelable;

/**
 * 活塞事件基类：上游 {@code net/minecraftforge/event/level/PistonEvent}
 * （{@code forge-1.20.1-47.4.28-sources.jar} 原文，{@code abstract}，继承 {@link BlockEvent}）。
 *
 * upstream: forge-1.20.1-47.4.28-sources.jar net/minecraftforge/event/level/PistonEvent.java
 *
 * <p><b>为什么继承 {@code BlockEvent}</b>：上游就是这么写的，{@code super(world, pos, world.getBlockState(pos))}——
 * 于是活塞事件的 {@code getState()} 是<b>活塞自己</b>的方块状态，不是被推的方块。这个继承关系决定了模组能不能
 * 把活塞事件当方块事件用的那些 handler 复用，抄漏了就是类型不兼容。
 *
 * <p><b>派发点</b>：{@link Pre} 在活塞更新方块状态之前（取消即不推），{@link Post} 在推完之后（{@link Pre} 被取消则不发）。
 * 我们的派发点见 {@code dev.unimute.host.builtin} 里的活塞钩子。
 */
public abstract class PistonEvent extends BlockEvent {

    private final class_2350 direction;
    private final PistonMoveType moveType;

    public PistonEvent(class_1937 world, class_2338 pos, class_2350 direction, PistonMoveType moveType) {
        super(world, pos, world.method_8320(pos));
        this.direction = direction;
        this.moveType = moveType;
    }

    /** 活塞的朝向。 */
    public class_2350 getDirection() {
        return this.direction;
    }

    /** 活塞位置沿朝向偏移一格——即「推出去的第一个位置」。 */
    public class_2338 getFaceOffsetPos() {
        return this.getPos().method_10093(direction);
    }

    /** 推出还是收回。 */
    public PistonMoveType getPistonMoveType() {
        return moveType;
    }

    /**
     * 这次移动的活塞结构解析器（上游：{@code new PistonStructureResolver(level, pos, direction, isExtend)}）。
     *
     * <p>上游在这里判 {@code getLevel() instanceof Level}：不是 {@code Level} 就返回 {@code null}。
     * 我们照抄这个分支——它不是防御性代码，而是 {@code BlockEvent} 的 {@code level} 字段类型是
     * {@code LevelAccessor}（可以更宽）而 {@code PistonStructureResolver} 只吃 {@code Level} 的现实。
     */
    public class_2674 getStructureHelper() {
        if (this.getLevel() instanceof class_1937 level) {
            return new class_2674(level, this.getPos(), this.getDirection(), this.getPistonMoveType().isExtend);
        }
        return null;
    }

    /** 推完之后的通知：{@link Pre} 被取消则不发。 */
    public static class Post extends PistonEvent {

        public Post(class_1937 world, class_2338 pos, class_2350 direction, PistonMoveType moveType) {
            super(world, pos, direction, moveType);
        }
    }

    /** 更新方块状态之前：取消即不推。 */
    @Cancelable
    public static class Pre extends PistonEvent {

        public Pre(class_1937 world, class_2338 pos, class_2350 direction, PistonMoveType moveType) {
            super(world, pos, direction, moveType);
        }
    }

    /** 两种移动方向；{@code isExtend} 是<b>公开字段</b>（上游就是字段，不是方法）。 */
    public enum PistonMoveType {
        EXTEND(true),
        RETRACT(false);

        public final boolean isExtend;

        PistonMoveType(boolean isExtend) {
            this.isExtend = isExtend;
        }
    }
}
