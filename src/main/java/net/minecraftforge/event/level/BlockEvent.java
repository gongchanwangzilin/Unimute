package net.minecraftforge.event.level;

import java.util.EnumSet;
import java.util.List;
import net.minecraft.class_1297;
import net.minecraft.class_1657;
import net.minecraft.class_1799;
import net.minecraft.class_1838;
import net.minecraft.class_1936;
import net.minecraft.class_1937;
import net.minecraft.class_2338;
import net.minecraft.class_2350;
import net.minecraft.class_2424;
import net.minecraft.class_2680;
import net.minecraftforge.common.ToolAction;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.eventbus.api.Cancelable;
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
 *       派发点见 {@code dev.unimute.host.builtin.CropGrowHook}（{@code CropBlock#randomTick} 的 HEAD/RETURN）；</li>
 *   <li>{@code EntityPlaceEvent}/{@code EntityMultiPlaceEvent}/{@code NeighborNotifyEvent}/
 *       {@code BlockToolModificationEvent}/{@code CreateFluidSourceEvent}/{@code FluidPlaceBlockEvent}/
 *       {@code PortalSpawnEvent}：{@code ForgeEventFactory} 的 7 条投递点各自的载体，签名与注解照上游；
 *       本类里它们只有数据与访问器，没有派发时机——派发由 {@code ForgeEventFactory} 那一侧调原版时发生。</li>
 * </ul>
 *
 * <h2>尚未声明</h2>
 *
 * <p>{@code BreakEvent}、{@code FarmlandTrampleEvent} 等嵌套类型暂缺。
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

    /**
     * 实体放下一个方块时投递；可取消（取消即「这次放置被否决」）。
     *
     * <p>载体状态取自 {@link BlockSnapshot}：上游对玩家与对其它实体取<b>不同的两格</b>——
     * 玩家放置时 super 的 {@code state} 与 {@code placedBlock} 都取 {@code getCurrentBlock()}，
     * 非玩家（例如末影人、发射器）取 {@code getReplacedBlock()}。这两格在上游就是两个字段，
     * 折成一个会让「谁放的」这条判据失效。
     */
    @Cancelable
    public static class EntityPlaceEvent extends BlockEvent {

        private final class_1297 entity;
        private final BlockSnapshot blockSnapshot;
        private final class_2680 placedBlock;
        private final class_2680 placedAgainst;

        public EntityPlaceEvent(BlockSnapshot blockSnapshot, class_2680 placedAgainst, class_1297 entity) {
            super(blockSnapshot.getLevel(), blockSnapshot.getPos(),
                    !(entity instanceof class_1657) ? blockSnapshot.getReplacedBlock() : blockSnapshot.getCurrentBlock());
            this.entity = entity;
            this.blockSnapshot = blockSnapshot;
            this.placedBlock = !(entity instanceof class_1657)
                    ? blockSnapshot.getReplacedBlock()
                    : blockSnapshot.getCurrentBlock();
            this.placedAgainst = placedAgainst;
        }

        public class_1297 getEntity() {
            return entity;
        }

        public BlockSnapshot getBlockSnapshot() {
            return blockSnapshot;
        }

        public class_2680 getPlacedBlock() {
            return placedBlock;
        }

        public class_2680 getPlacedAgainst() {
            return placedAgainst;
        }
    }

    /**
     * 一次放置替换了多个方块（床、门、大箱子…）时投递；可取消。
     *
     * <p>{@code blockSnapshots} 从第一个快照派生出 {@link EntityPlaceEvent} 的三格，其余只在这个列表里。
     */
    @Cancelable
    public static class EntityMultiPlaceEvent extends EntityPlaceEvent {

        private final List<BlockSnapshot> blockSnapshots;

        public EntityMultiPlaceEvent(List<BlockSnapshot> blockSnapshots, class_2680 placedAgainst, class_1297 entity) {
            super(blockSnapshots.get(0), placedAgainst, entity);
            this.blockSnapshots = List.copyOf(blockSnapshots);
        }

        public List<BlockSnapshot> getReplacedBlockSnapshots() {
            return blockSnapshots;
        }
    }

    /** 方块变化通知邻居之前投递；可取消。{@code notifiedSides} 是该通知方向的集合。 */
    @Cancelable
    public static class NeighborNotifyEvent extends BlockEvent {

        private final EnumSet<class_2350> notifiedSides;
        private final boolean forceRedstoneUpdate;

        public NeighborNotifyEvent(class_1937 level, class_2338 pos, class_2680 state,
                EnumSet<class_2350> notifiedSides, boolean forceRedstoneUpdate) {
            super(level, pos, state);
            this.notifiedSides = notifiedSides;
            this.forceRedstoneUpdate = forceRedstoneUpdate;
        }

        public EnumSet<class_2350> getNotifiedSides() {
            return notifiedSides;
        }

        /** {@code setBlock} 的 flags 里 0x16 这一位是否被显式要求了红石更新。 */
        public boolean getForceRedstoneUpdate() {
            return forceRedstoneUpdate;
        }
    }

    /**
     * 工具（{@code ToolAction}）改方块之前投递；可取消。
     *
     * <p>{@code setFinalState} 是模组给出目标状态的那一格：没改过就回原状态；{@code isCanceled()} 为真时
     * 那个值被忽略、整个工具动作作废。
     */
    @Cancelable
    public static class BlockToolModificationEvent extends BlockEvent {

        private final class_1838 context;
        private final ToolAction toolAction;
        private final boolean simulate;
        private class_2680 state;

        public BlockToolModificationEvent(class_2680 originalState, class_1838 context, ToolAction toolAction,
                boolean simulate) {
            super(context.method_8045(), context.method_8037(), originalState);
            this.context = context;
            this.state = originalState;
            this.toolAction = toolAction;
            this.simulate = simulate;
        }

        public class_1657 getPlayer() {
            return this.context.method_8036();
        }

        public class_1799 getHeldItemStack() {
            return this.context.method_8041();
        }

        public ToolAction getToolAction() {
            return this.toolAction;
        }

        /** 为真表示这次只是「问一下」，不允许真的改世界。 */
        public boolean isSimulated() {
            return this.simulate;
        }

        public class_1838 getContext() {
            return context;
        }

        public void setFinalState(class_2680 finalState) {
            this.state = finalState;
        }

        public class_2680 getFinalState() {
            return state;
        }
    }

    /**
     * 流体自己造出一个源方块之前投递。
     *
     * <p>它不是 {@link BlockEvent} 的子类（上游就没有它的 {@code level}/{@code pos} 之外的载体），
     * 三格数据自己带，三态结果由 {@code @HasResult} 决定。
     */
    @HasResult
    public static class CreateFluidSourceEvent extends Event {

        private final class_1937 level;
        private final class_2338 pos;
        private final class_2680 state;

        public CreateFluidSourceEvent(class_1937 level, class_2338 pos, class_2680 state) {
            this.level = level;
            this.pos = pos;
            this.state = state;
        }

        public class_1937 getLevel() {
            return level;
        }

        public class_2338 getPos() {
            return pos;
        }

        public class_2680 getState() {
            return state;
        }
    }

    /** 流体把某个位置换成方块之前投递；可取消。 */
    @Cancelable
    public static class FluidPlaceBlockEvent extends BlockEvent {

        private final class_2338 liquidPos;
        private class_2680 newState;
        private final class_2680 origState;

        public FluidPlaceBlockEvent(class_1936 level, class_2338 pos, class_2338 liquidPos, class_2680 state) {
            super(level, pos, state);
            this.liquidPos = liquidPos;
            this.newState = state;
            this.origState = level.method_8320(pos);
        }

        public class_2338 getLiquidPos() {
            return liquidPos;
        }

        public class_2680 getNewState() {
            return newState;
        }

        public void setNewState(class_2680 state) {
            this.newState = state;
        }

        public class_2680 getOriginalState() {
            return origState;
        }
    }

    /** 下界传送门成形之前投递；可取消（取消即「别生成」）。 */
    @Cancelable
    public static class PortalSpawnEvent extends BlockEvent {

        private final class_2424 size;

        public PortalSpawnEvent(class_1936 level, class_2338 pos, class_2680 state, class_2424 size) {
            super(level, pos, state);
            this.size = size;
        }

        public class_2424 getPortalSize() {
            return size;
        }
    }
}
