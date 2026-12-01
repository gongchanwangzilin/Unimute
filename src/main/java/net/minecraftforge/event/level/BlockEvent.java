package net.minecraftforge.event.level;

import net.minecraft.class_1936;
import net.minecraft.class_1937;
import net.minecraft.class_2338;
import net.minecraft.class_2680;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.Event.HasResult;

/**
 * 上游 {@code net/minecraftforge/event/level/BlockEvent}（{@code forge-1.20.1-47.4.28-sources.jar} 原文）。
 *
 * <h2>本轮落地</h2>
 *
 * <ul>
 *   <li>基类 {@code BlockEvent}：{@code level}/{@code pos}/{@code state} 三个字段与三个访问器，构造器签名照抄；</li>
 *   <li>{@code CropGrowEvent} 与其 {@code Pre}（{@code @HasResult}）/{@code Post}（带 {@code originalState}）。
 *       派发点见 {@code dev.unimute.host.builtin.CropGrowHook}（{@code CropBlock#randomTick} 的 HEAD/RETURN）。</li>
 * </ul>
 *
 * <h2>尚未声明</h2>
 *
 * <p>{@code BreakEvent}、{@code FarmlandTrampleEvent}、{@code PortalSpawnEvent}、{@code EntityPlaceEvent}、
 * {@code NeighborNotifyEvent}、{@code FluidPlaceBlockEvent}、{@code BlockToolModificationEvent} 等嵌套类型暂缺。
 * 上游 {@code BreakEvent} 的构造器直接调 {@code ForgeHooks.isCorrectToolForDrops} 与
 * {@code BlockState#getExpDrop}，前者在我们这里还没有（{@code class_2680} 上没有该成员，属补丁面投影债），
 * 照抄会得到「能编过但语义是假的」实现——那比缺一个类型更贵：模组会按假值分支，而日志里什么都没有。
 * 所以这里只落能真派发的那一族，其余等接缝齐了再补。
 */
public class BlockEvent extends Event {

    private final class_1936 level;
    private final class_2338 pos;
    private final class_2680 state;

    public BlockEvent(class_1936 level, class_2338 pos, class_2680 state) {
        this.level = level;
        this.pos = pos;
        this.state = state;
    }

    public class_1936 getLevel() {
        return level;
    }

    public class_2338 getPos() {
        return pos;
    }

    public class_2680 getState() {
        return state;
    }

    /** 「会长大」的方块（原版作物、仙人掌、紫颂花…）在随机刻里要推进生长阶段时的事件族。 */
    public static class CropGrowEvent extends BlockEvent {

        public CropGrowEvent(class_1937 level, class_2338 pos, class_2680 state) {
            super(level, pos, state);
        }

        /**
         * 生长判定。上游用 {@code Result} 三态：{@code DEFAULT} 交给原版、{@code ALLOW} 强制推进、
         * {@code DENY} 阻止推进。
         *
         * <p><b>我们只实现了 {@code DENY}</b>：派发点挂在 {@code CropBlock#randomTick} 的 HEAD，
         * {@code DENY} 时取消这次随机刻（等价于「这一步不长」）；{@code ALLOW} 要求强制推进，
         * 而原版的生长是「随机数落在阈值内」才知道长不长，宿主没有等价的推力——
         * 收到 {@code ALLOW} 时记一行 {@code crop-grow allow-unsupported …} 并按 {@code DEFAULT} 处理，
         * 不假装做到了。
         */
        @HasResult
        public static class Pre extends CropGrowEvent {

            public Pre(class_1937 level, class_2338 pos, class_2680 state) {
                super(level, pos, state);
            }
        }

        /** 已经长完之后的通知；{@code original} 是长之前的方块状态。 */
        public static class Post extends CropGrowEvent {

            private final class_2680 originalState;

            public Post(class_1937 level, class_2338 pos, class_2680 original, class_2680 state) {
                super(level, pos, state);
                this.originalState = original;
            }

            public class_2680 getOriginalState() {
                return originalState;
            }
        }
    }
}
