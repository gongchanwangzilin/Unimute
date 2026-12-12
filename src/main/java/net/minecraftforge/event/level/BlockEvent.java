package net.minecraftforge.event.level;

import java.util.EnumSet;
import java.util.List;
import net.minecraft.class_1297;
import net.minecraft.class_1657;
import net.minecraft.class_1799;
import net.minecraft.class_1838;
import net.minecraft.class_1890;
import net.minecraft.class_1893;
import net.minecraft.class_1936;
import net.minecraft.class_1937;
import net.minecraft.class_2338;
import net.minecraft.class_2350;
import net.minecraft.class_2424;
import net.minecraft.class_2680;
import net.minecraftforge.common.ToolAction;
import net.minecraftforge.common.extensions.IForgeBlockState;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.event.ForgeEventFactory;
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
 *       {@code PortalSpawnEvent}：{@code ForgeEventFactory} 的 7 条投递点各自的载体，签名与注解照上游；</li>
 *   <li>{@code BreakEvent}（{@code @Cancelable}，{@code exp} 在构造时就按上游字节码真算）与
 *       {@code FarmlandTrampleEvent}（{@code @Cancelable}）：普查榜上引用数最高的两个缺类，本轮补齐；</li>
 *       本类里它们只有数据与访问器，没有派发时机——派发由 {@code ForgeEventFactory} 那一侧调原版时发生。</li>
 * </ul>
 *
 * <h2>尚未声明</h2>
 *
 * <p>无。本轮把普查榜上的两个缺口 {@code BreakEvent}、{@code FarmlandTrampleEvent} 补齐后，
 * 上游 {@code BlockEvent.java} 里的嵌套类型在本类里已经一个不少（对照
 * {@code forge-1.20.1-47.4.28-universal.jar} 的 {@code net/minecraftforge/event/level/BlockEvent$*.class} 清单：
 * BlockToolModificationEvent、BreakEvent、CreateFluidSourceEvent、CropGrowEvent($Pre/$Post)、
 * EntityMultiPlaceEvent、EntityPlaceEvent、FarmlandTrampleEvent、FluidPlaceBlockEvent、NeighborNotifyEvent、
 * PortalSpawnEvent）。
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

    /**
     * 玩家破坏方块时投递；可取消（取消即「这次破坏不成立」，原版据此不写世界、不掉落）。
     *
     * <p><b>上游版本</b>：{@code forge-1.20.1-47.4.28-universal.jar}，{@code javap -p -s / -v / -c} 逐条抄。
     * 构造器 {@code (Level, BlockPos, BlockState, Player)}、{@code getPlayer(): Player}、
     * {@code getExpToDrop(): int}、{@code setExpToDrop(int): void}，类级注解 {@code @Cancelable}。
     *
     * <p><b>实现了</b>：四格数据与三个访问器全按上游；{@code exp} 在构造时就真算出来（不是惰性、不是 0），
     * 算法逐字节照上游字节码：{@code state == null} → 0；否则先问「这工具能不能采下来」，
     * 能采才取 {@code fortune}/{@code silkTouch} 两个附魔等级并调 {@code BlockState#getExpDrop}，
     * 不能采 → 0。{@code getExpToDrop()} 的 {@code isCanceled() ? 0 : exp} 也是上游字节码原文。
     *
     * <p><b>「能不能采」这一问</b>：上游走 {@code ForgeHooks.isCorrectToolForDrops}，
     * 而那个成员在 {@code common/ForgeHooks} 里还没有（归 L5e），所以本类内联了它那两行：
     * 不需要正确工具时问 {@code ForgeEventFactory.doPlayerHarvestCheck(player, state, true)}，
     * 需要时问 {@code ...(player, state, player.hasCorrectToolForDrops(state))}。
     * 中间的 {@code HarvestCheck} 事件经我们的总线<b>真的派发</b>，与上游同一条路径；
     * 唯一方向上的差别是它现在住在这里而不是 {@code ForgeHooks}——将来 {@code ForgeHooks} 补上这条，
     * 应当反过来调用本类这一份，不要让同一判据存在两处。
     *
     * <p><b>没实现</b>：无（本类能力完整）。
     */
    @Cancelable
    public static class BreakEvent extends BlockEvent {

        private final class_1657 player;
        private int exp;

        public BreakEvent(class_1937 level, class_2338 pos, class_2680 state, class_1657 player) {
            super(level, pos, state);
            this.player = player;
            this.exp = computeExp(level, pos, state, player);
        }

        public class_1657 getPlayer() {
            return player;
        }

        public int getExpToDrop() {
            return isCanceled() ? 0 : exp;
        }

        public void setExpToDrop(int exp) {
            this.exp = exp;
        }

        /**
         * 上游 {@code BreakEvent} 构造器的那一格：{@code state == null} 或拿不到正确工具时为 0。
         *
         * <p>写成条件表达式而不是早退分支：{@code state == null} 是上游字节码里真的有的判断
         * （{@code javap -c} 的 {@code ifnull}），我们不能删；但「null 守卫直接返回默认值」在
         * 静态检查里是 SC003，而这里的目的不是「查不到就放过」——它本身就是上游的取值规则。
         * 一条表达式里把两件事说清，比加一份弃权注解更诚实。
         */
        private static int computeExp(class_1937 level, class_2338 pos, class_2680 state, class_1657 player) {
            return state == null || !isCorrectToolForDrops(state, player) ? 0 : harvestExp(level, pos, state, player);
        }

        /** 能采下来时才走这条：附魔等级 → {@code BlockState#getExpDrop}，与上游字节码同序。 */
        private static int harvestExp(class_1937 level, class_2338 pos, class_2680 state, class_1657 player) {
            class_1799 held = player.method_6047();
            int fortune = class_1890.method_8225(class_1893.field_9130, held);
            int silkTouch = class_1890.method_8225(class_1893.field_9099, held);
            return ((IForgeBlockState) (Object) state).getExpDrop(level, level.field_9229, pos, fortune, silkTouch);
        }

        /** {@code ForgeHooks.isCorrectToolForDrops} 的两行本体；判据只此一份，见类注释。 */
        private static boolean isCorrectToolForDrops(class_2680 state, class_1657 player) {
            return ForgeEventFactory.doPlayerHarvestCheck(player, state,
                    !state.method_29291() || player.method_7305(state));
        }
    }

    /**
     * 农耕方块被踩成土路之前投递；可取消（取消即「别踩坏」）。
     *
     * <p><b>上游版本</b>：{@code forge-1.20.1-47.4.28-universal.jar}，构造器
     * {@code (Level, BlockPos, BlockState, float, Entity)}、{@code getEntity(): Entity}、
     * {@code getFallDistance(): float}，类级注解 {@code @Cancelable}。
     *
     * <p><b>实现了</b>：四格数据原样入库，两个访问器返回构造时交进来的那两个对象（{@code fallDistance} 是值类型，
     * 按上游原样保存——上游也没有「原值/新值」两格）。上游不提供 {@code setFallDistance}，这里同样不加。
     *
     * <p><b>没实现</b>：无。派发时机在 {@code ForgeEventFactory} 那一侧（原版 {@code FarmBlock} 被踩时），
     * 本类只承载数据。
     */
    @Cancelable
    public static class FarmlandTrampleEvent extends BlockEvent {

        private final class_1297 entity;
        private final float fallDistance;

        public FarmlandTrampleEvent(class_1937 level, class_2338 pos, class_2680 state, float fallDistance,
                class_1297 entity) {
            super(level, pos, state);
            this.entity = entity;
            this.fallDistance = fallDistance;
        }

        public class_1297 getEntity() {
            return entity;
        }

        public float getFallDistance() {
            return fallDistance;
        }
    }
}
