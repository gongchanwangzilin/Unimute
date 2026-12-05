package net.minecraftforge.common.extensions;

import java.util.Optional;
import java.util.function.BiConsumer;
import net.minecraft.class_1920;
import net.minecraft.class_1922;
import net.minecraft.class_1927;
import net.minecraft.class_1936;
import net.minecraft.class_1937;
import net.minecraft.class_1299;
import net.minecraft.class_2338;
import net.minecraft.class_2350;
import net.minecraft.class_239;
import net.minecraft.class_243;
import net.minecraft.class_2470;
import net.minecraft.class_2498;
import net.minecraft.class_2680;
import net.minecraft.class_3218;
import net.minecraft.class_3610;
import net.minecraft.class_3619;
import net.minecraft.class_3620;
import net.minecraft.class_4538;
import net.minecraft.class_4643;
import net.minecraft.class_5819;
import net.minecraft.class_7;
import net.minecraft.class_8235;
import net.minecraft.class_1317;
import net.minecraft.class_1297;
import net.minecraft.class_1308;
import net.minecraft.class_1309;
import net.minecraft.class_1657;
import net.minecraft.class_1799;
import net.minecraft.class_1838;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.IPlantable;
import net.minecraftforge.common.ToolAction;
import net.minecraftforge.common.ToolActions;
import net.minecraftforge.fml.loading.FMLEnvironment;

/**
 * Forge 给 {@code Block} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeBlock}）。
 *
 * <p><b>为什么这个接口必须存在</b>：模组调用的 {@code block.getFriction(state, …)}、{@code block.canSustainPlant(…)}
 * 不是原版 {@code Block} 的成员，而是 Forge 让 {@code Block} 实现的接口里的方法；{@link IForgeBlockState}
 * 的全部 {@code default} 也都转交到这里。第十三轮真实启动的
 * {@code NoClassDefFoundError} 起点就在这里：{@code class_2248} 的构造器链上要找这个类。
 *
 * <p><b>依据</b>：上游 sources（{@code forge-1.20.1-47.4.28-sources.jar}，只作阅读依据）逐个方法抄写，
 * 类名/成员名经 {@code libs/maps} 的 Tiny 表机械翻成 intermediary，方法体是上游原文的机械转写；
 * 声明面与 universal jar 的成员表逐条对齐（54 条 {@code default} + 1 条上游抽象声明）。
 *
 * <p><b>照上游实现了什么</b>：{@code getBedDirection}、{@code isConduitFrame}、{@code canStickTo}、
 * {@code getFlammability}、{@code getExpDrop}（上游默认 0）、{@code isSlimeBlock}、{@code canEntityDestroy} 等
 * 全部按上游原文实现——包括「默认返回 {@code false}/{@code null}」的那些，那是上游给方块的默认，不是我们的占位。
 * 需要工具判定/火焰表/原版静态表的几处，上游本身就是转调（{@code ForgeHooks} / {@code FireBlock}），照抄。
 *
 * <p><b>会抛的成员</b>：{@link #canSustainPlant}（上游在接口上抽象、实现在补丁后的 {@code Block} 里）、
 * {@link #getToolModifiedState}（要 {@code AxeItem}/{@code ShovelItem} 的 Forge 静态表）、
 * {@link #supportsExternalFaceHiding}（要客户端渲染层数据集）、{@link #canBeHydrated}（要流体侧）。
 * 四条都抛带码 {@code BLOCK_EXTENSION_UNIMPLEMENTED} 的 {@link UnsupportedOperationException}，
 * 理由逐条写在成员注释里；**一律不返回假值**——假值会让模组按错的前提走分支。
 */
public interface IForgeBlock {

    /** 上游 {@code private Block self()}：{@code (Block)this}。 */
    @SuppressWarnings("unchecked")
    private net.minecraft.class_2248 self() {
        return (net.minecraft.class_2248) (Object) this;
    }

    /**
     * 方块自身的滑度（上游 {@code self().getFriction()}）；按坐标/实体的分档在 {@link IForgeBlockState} 那一侧。
     */
    default float getFriction(
            net.minecraft.class_2680 state,
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1297 entity) {
        return self().method_9499();
    }

    /**
     * 上游 {@code state.getLightEmission()}：读状态自身的发光值。
     */
    default int getLightEmission(
            net.minecraft.class_2680 state,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos) {
        return state.method_26213();
    }

    /**
     * 上游：状态带 {@code BlockTags.CLIMBABLE} 即可攀爬。
     */
    default boolean isLadder(
            net.minecraft.class_2680 state,
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1309 entity) {
        return state.method_26164(net.minecraft.class_3481.field_22414);
    }

    /**
     * 上游：方块是梯子且该活板门朝上打开时，梯子旁的活板门可攀爬。
     */
    default boolean makesOpenTrapdoorAboveClimbable(
            net.minecraft.class_2680 state,
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2680 trapdoorState) {
        return state.method_26204() instanceof net.minecraft.class_2399 && state.method_11654(net.minecraft.class_2399.field_11253) == trapdoorState.method_11654(net.minecraft.class_2533.field_11177);
    }

    /**
     * 上游：方块是 {@code Blocks.FIRE} 或 {@code Blocks.SOUL_FIRE}。
     */
    default boolean isBurning(
            net.minecraft.class_2680 state,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos) {
        return this == net.minecraft.class_2246.field_10036 || this == net.minecraft.class_2246.field_10164;
    }

    /**
     * 玩家手上的工具能不能采下这个方块（{@code ForgeHooks.isCorrectToolForDrops}）。
     *
     * <p>上游 {@code ForgeHooks.isCorrectToolForDrops(state, player)}：不需要正确工具就返回「事件判定的默认 true」，否则问 {@code player.hasCorrectToolForDrops(state)}；其中「事件判定的默认值」来自 {@code ForgeEventFactory.doPlayerHarvestCheck}，而本宿主还没有事件工厂。少这一半就等于不通知订阅了 {@code PlayerEvent.HarvestCheck} 的模组（保护类模组会认为没人查过），所以带码抛，而不是只做原版那一半。
     *
     * @throws UnsupportedOperationException 恒抛：{@code BLOCK_EXTENSION_UNIMPLEMENTED: IForgeBlock#canHarvestBlock}（事件 {@code ForgeEventFactory.doPlayerHarvestCheck} 未承载）
     */
    default boolean canHarvestBlock(
            net.minecraft.class_2680 state,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1657 player) {
        throw unimplemented("canHarvestBlock", "事件 {@code ForgeEventFactory.doPlayerHarvestCheck} 未承载");
    }

    /**
     * 上游：先让方块做销毁回调，再按流体的放置规则写回（{@code level.setBlock}，客户端 11、服务端 3）——这三段都是上游原样。
     */
    default boolean onDestroyedByPlayer(
            net.minecraft.class_2680 state,
            net.minecraft.class_1937 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1657 player,
            boolean willHarvest,
            net.minecraft.class_3610 fluid) {
        self().method_9576(level, pos, state, player);
         return level.method_8652(pos, fluid.method_15759(), level.field_9236 ? 11 : 3);
    }

    /**
     * 上游：方块是 {@code BedBlock}。
     */
    default boolean isBed(
            net.minecraft.class_2680 state,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1297 player) {
        return self() instanceof net.minecraft.class_2244;
    }

    /**
     * 上游：床且该维度允许睡觉时，按床朝向算重生点；否则 {@code Optional.empty()}。
     */
    default Optional<net.minecraft.class_243> getRespawnPosition(
            net.minecraft.class_2680 state,
            net.minecraft.class_1299<?> type,
            net.minecraft.class_4538 levelReader,
            net.minecraft.class_2338 pos,
            float orientation,
            net.minecraft.class_1309 entity) {
        if (isBed(state, levelReader, pos, entity) && levelReader instanceof net.minecraft.class_1937 level && net.minecraft.class_2244.method_27352(level))
         {
         return net.minecraft.class_2244.method_9484(type, levelReader, pos, state.method_11654(net.minecraft.class_2244.field_11177), orientation);
         }
         return Optional.empty();
    }

    /**
     * 上游 {@code state.isValidSpawn(level, pos, entityType)}：生物能否生成在状态上。
     */
    default boolean isValidSpawn(
            net.minecraft.class_2680 state,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1317.class_1319 type,
            net.minecraft.class_1299<?> entityType) {
        return state.method_26170(level, pos, entityType);
    }

    /**
     * 上游：把 {@code OCCUPIED} 属性写回世界（{@code level.setBlock(pos, …, 3)}）。
     */
    default void setBedOccupied(
            net.minecraft.class_2680 state,
            net.minecraft.class_1937 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1309 sleeper,
            boolean occupied) {
        level.method_8652(pos, state.method_11657(net.minecraft.class_2244.field_9968, occupied), 3);
    }

    /**
     * 上游：读 {@code HorizontalDirectionalBlock.FACING}。
     */
    default net.minecraft.class_2350 getBedDirection(
            net.minecraft.class_2680 state,
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos) {
        return state.method_11654(net.minecraft.class_2383.field_11177);
    }

    /**
     * 方块自身的爆炸抗性（上游 {@code self().getExplosionResistance()}）；按坐标的分档在状态侧。
     */
    default float getExplosionResistance(
            net.minecraft.class_2680 state,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1927 explosion) {
        return self().method_9520();
    }

    /**
     * 上游 {@code self().getCloneItemStack(level, pos, state)}：创造模式取方块给的那一种。
     */
    default net.minecraft.class_1799 getCloneItemStack(
            net.minecraft.class_2680 state,
            net.minecraft.class_239 target,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1657 player) {
        return self().method_9574(level, pos, state);
    }

    /**
     * 上游默认 {@code false}＝沿用原版落地粒子（模组覆写成 {@code true} 才接管）。
     */
    default boolean addLandingEffects(
            net.minecraft.class_2680 state1,
            net.minecraft.class_3218 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2680 state2,
            net.minecraft.class_1309 entity,
            int numberOfParticles) {
        return false;
    }

    /**
     * 上游默认 {@code false}＝沿用原版奔跑粒子。
     */
    default boolean addRunningEffects(
            net.minecraft.class_2680 state,
            net.minecraft.class_1937 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1297 entity) {
        return false;
    }

    /**
     * 能不能在这块方块上种下这株植物（上游按 {@code PlantType} 与土壤标签判定）。
     *
     * <p>上游在接口上是**抽象声明**，实现写在 Forge 补丁后的 {@code Block#canSustainPlant} 里（按 {@code PlantType} 与土壤标签判定）；本宿主不做成员注入，拿不到那段实现，因此这里带码抛而不是返回 {@code false}：返回 {@code false} 会让「能种的土」被判成不能种，属静默错。
     *
     * @throws UnsupportedOperationException 恒抛：{@code BLOCK_EXTENSION_UNIMPLEMENTED: IForgeBlock#canSustainPlant}（上游声明为抽象、实现位于补丁后的 Block——本宿主无成员注入）
     */
    default boolean canSustainPlant(
            net.minecraft.class_2680 state,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2350 facing,
            IPlantable plantable) {
        throw unimplemented("canSustainPlant", "上游声明为抽象、实现位于补丁后的 Block——本宿主无成员注入");
    }

    /**
     * 上游默认 {@code false}＝不接管植树，由原版树干放置器决定。
     */
    default boolean onTreeGrow(
            net.minecraft.class_2680 state,
            net.minecraft.class_4538 level,
            BiConsumer<net.minecraft.class_2338, net.minecraft.class_2680> placeFunction,
            net.minecraft.class_5819 randomSource,
            net.minecraft.class_2338 pos,
            net.minecraft.class_4643 config) {
        return false;
    }

    /**
     * 上游：状态是 {@code Blocks.FARMLAND} 且 {@code MOISTURE} 大于 0。
     */
    default boolean isFertile(
            net.minecraft.class_2680 state,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos) {
        if (state.method_27852(net.minecraft.class_2246.field_10362))
         return state.method_11654(net.minecraft.class_2344.field_11009) > 0;
         return  false;
    }

    /**
     * 上游：方块是海晶石 / 海晶石砖 / 暗海晶石 / 海晶灯之一。
     */
    default boolean isConduitFrame(
            net.minecraft.class_2680 state,
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2338 conduit) {
        return  state.method_26204() == net.minecraft.class_2246.field_10135 ||
         state.method_26204() == net.minecraft.class_2246.field_10006 ||
         state.method_26204() == net.minecraft.class_2246.field_10174 ||
         state.method_26204() == net.minecraft.class_2246.field_10297;
    }

    /**
     * 上游：状态带 {@code BlockTags.NETHER_PORTAL_FRAME}。
     */
    default boolean isPortalFrame(
            net.minecraft.class_2680 state,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos) {
        return state.method_27852(net.minecraft.class_2246.field_10540);
    }

    /**
     * 上游默认 {@code 0}（经验掉落）。这是**上游的默认值**，不是我们编的：模组方块覆写它给出自己的经验。
     */
    default int getExpDrop(
            net.minecraft.class_2680 state,
            net.minecraft.class_4538 level,
            net.minecraft.class_5819 randomSource,
            net.minecraft.class_2338 pos,
            int fortuneLevel,
            int silkTouchLevel) {
        return 0;
    }

    /**
     * 上游 {@code state.rotate(direction)}。
     */
    default net.minecraft.class_2680 rotate(
            net.minecraft.class_2680 state,
            net.minecraft.class_1936 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2470 direction) {
        return state.method_26186(direction);
    }

    /**
     * 上游：状态带 {@code BlockTags.ENCHANTMENT_POWER_PROVIDER} 时给 1，否则 0。
     */
    default float getEnchantPowerBonus(
            net.minecraft.class_2680 state,
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos) {
        return state.method_26164(net.minecraft.class_3481.field_44472) ? 1: 0;
    }

    /**
     * 上游空实现：方块默认不关心邻居更新（模组覆写才有行为）。
     */
    default void onNeighborChange(
            net.minecraft.class_2680 state,
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2338 neighbor) {
        // 上游默认空实现。
    }

    /**
     * 上游 {@code state.shouldCheckWeakPower(level, pos)}。
     */
    default boolean shouldCheckWeakPower(
            net.minecraft.class_2680 state,
            net.minecraft.class_8235 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2350 side) {
        return state.method_26212(level, pos);
    }

    /**
     * 上游默认 {@code false}：不特别通知弱变化。
     */
    default boolean getWeakChanges(
            net.minecraft.class_2680 state,
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos) {
        return false;
    }

    /**
     * 上游 {@code self().getSoundType(state)}。
     */
    default net.minecraft.class_2498 getSoundType(
            net.minecraft.class_2680 state,
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1297 entity) {
        return self().method_9573(state);
    }

    /**
     * 上游：只有 {@code BeaconBeamBlock} 有色（取其颜色分量），其余返回 {@code null}＝不改光束颜色。
     */
    default float[] getBeaconColorMultiplier(
            net.minecraft.class_2680 state,
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2338 beaconPos) {
        if (self() instanceof net.minecraft.class_4275)
         return ((net.minecraft.class_4275) self()).method_10622().method_7787();
         return null;
    }

    /**
     * 上游默认返回状态自己；流体方块覆写它，让水下视角按流体的状态算。
     */
    default net.minecraft.class_2680 getStateAtViewpoint(
            net.minecraft.class_2680 state,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_243 viewpoint) {
        return state;
    }

    /**
     * 上游：岩浆给 {@code LAVA}，会烧的状态给 {@code DAMAGE_FIRE}，其余 {@code null}＝原版行为。
     */
    default net.minecraft.class_7 getBlockPathType(
            net.minecraft.class_2680 state,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1308 mob) {
        return state.method_26204() == net.minecraft.class_2246.field_10164 ? net.minecraft.class_7.field_14 : ((IForgeBlockState) (Object) state).isBurning(level, pos) ? net.minecraft.class_7.field_3 : null;
    }

    /**
     * 上游：危险形状给 {@code DANGER_OTHER}，能烧的给 {@code DANGER_FIRE}，其余 {@code null}。
     */
    default net.minecraft.class_7 getAdjacentBlockPathType(
            net.minecraft.class_2680 state,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1308 mob,
            net.minecraft.class_7 originalType) {
        if (state.method_27852(net.minecraft.class_2246.field_16999)) return net.minecraft.class_7.field_5;
         else if (net.minecraft.class_14.method_27138(state)) return net.minecraft.class_7.field_9;
         else return null;
    }

    /**
     * 上游：只有 {@code Blocks.SLIME_BLOCK} 是史莱姆块（粘性由 {@link #isStickyBlock} 单独判）。
     */
    default boolean isSlimeBlock(net.minecraft.class_2680 state) {
        return state.method_26204() == net.minecraft.class_2246.field_10030;
    }

    /**
     * 上游：粘液块与蜂蜜块都是粘性块。
     */
    default boolean isStickyBlock(net.minecraft.class_2680 state) {
        return state.method_26204() == net.minecraft.class_2246.field_10030 || state.method_26204() == net.minecraft.class_2246.field_21211;
    }

    /**
     * 上游：粘液块与蜂蜜块互不相粘，其余按任一方是否粘性块判断。
     */
    default boolean canStickTo(net.minecraft.class_2680 state, net.minecraft.class_2680 other) {
        if (state.method_26204() == net.minecraft.class_2246.field_21211 && other.method_26204() == net.minecraft.class_2246.field_10030) return false;
         if (state.method_26204() == net.minecraft.class_2246.field_10030 && other.method_26204() == net.minecraft.class_2246.field_21211) return false;
         return ((IForgeBlockState) (Object) state).isStickyBlock() || ((IForgeBlockState) (Object) other).isStickyBlock();
    }

    /**
     * 上游：取 {@code FireBlock} 对该状态的燃烧几率。
     */
    default int getFlammability(
            net.minecraft.class_2680 state,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2350 direction) {
        if (!fireOddsArePublic()) {
         throw unimplemented("getFlammability", "FireBlock#getBurnOdds 在运行期字节里不是 public：AT 加宽没生效");
        }
        return ((net.minecraft.class_2358) net.minecraft.class_2246.field_10036).method_10190(state);
    }

    /**
     * 上游：{@code getFlammability(…) > 0}。
     */
    default boolean isFlammable(
            net.minecraft.class_2680 state,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2350 direction) {
        return ((IForgeBlockState) (Object) state).getFlammability(level, pos, direction) > 0;
    }

    /**
     * 上游空实现：默认不着火处理（模组覆写才有行为）。
     */
    default void onCaughtFire(
            net.minecraft.class_2680 state,
            net.minecraft.class_1937 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2350 direction,
            net.minecraft.class_1309 igniter) {
        // 上游默认空实现。
    }

    /**
     * 上游：取 {@code FireBlock} 对该状态的蔓延速度。
     */
    default int getFireSpreadSpeed(
            net.minecraft.class_2680 state,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2350 direction) {
        if (!fireOddsArePublic()) {
         throw unimplemented("getFireSpreadSpeed", "FireBlock#getIgniteOdds 在运行期字节里不是 public：AT 加宽没生效");
        }
        return ((net.minecraft.class_2358) net.minecraft.class_2246.field_10036).method_10191(state);
    }

    /**
     * 上游：状态带该维度{@code 无限燃烧}标签（维度 {@code infiniburn} 标签）。
     */
    default boolean isFireSource(
            net.minecraft.class_2680 state,
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2350 direction) {
        return state.method_26164(level.method_8597().comp_654());
    }

    /**
     * 上游：末影龙只看 {@code BlockTags.DRAGON_IMMUNE}；凋灵/凋灵之首看爆炸抗性；其余可破坏。
     */
    default boolean canEntityDestroy(
            net.minecraft.class_2680 state,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1297 entity) {
        if (entity instanceof net.minecraft.class_1510)
         {
         return !this.self().method_9564().method_26164(net.minecraft.class_3481.field_17753);
         }
         else if ((entity instanceof net.minecraft.class_1528) ||
         (entity instanceof net.minecraft.class_1687))
         {
         return state.method_26215() || net.minecraft.class_1528.method_6883(state);
         }
         return true;
    }

    /**
     * 上游 {@code state.getBlock().shouldBlockExplode(…)} 的反面之外的原版判定（{@code Block#dropFromExplosion}）。
     */
    default boolean canDropFromExplosion(
            net.minecraft.class_2680 state,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1927 explosion) {
        return state.method_26204().method_9533(explosion);
    }

    /**
     * 上游：把位置换成空气（{@code Blocks.AIR.defaultBlockState()}，flag 3），再调方块的爆炸回调。
     */
    default void onBlockExploded(
            net.minecraft.class_2680 state,
            net.minecraft.class_1937 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1927 explosion) {
        level.method_8652(pos, net.minecraft.class_2246.field_10124.method_9564(), 3);
         self().method_9586(level, pos, explosion);
    }

    /**
     * 上游：活板门/橡木栅栏一类整格碰撞（{@code BlockTags.TALL_*}）或 {@code FenceGateBlock}。
     */
    default boolean collisionExtendsVertically(
            net.minecraft.class_2680 state,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1297 collidingEntity) {
        return state.method_26164(net.minecraft.class_3481.field_16584) || state.method_26164(net.minecraft.class_3481.field_15504) || self() instanceof net.minecraft.class_2349;
    }

    /**
     * 上游：半透明方块与树叶显示流体覆盖层。
     */
    default boolean shouldDisplayFluidOverlay(
            net.minecraft.class_2680 state,
            net.minecraft.class_1920 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_3610 fluidState) {
        return state.method_26204() instanceof net.minecraft.class_2373 || state.method_26204() instanceof net.minecraft.class_2397;
    }

    /**
     * 工具改造（斧削皮、铲压路、锄耕地）：给定 {@code ToolAction} 与该状态，返回改造后的状态；上游在工具命中方块时调它。
     *
     * <p>工具改造链需要 Forge 补丁进 {@code AxeItem}/{@code ShovelItem} 的静态表（{@code getAxeStrippingState}、{@code getShovelPathingState}）以及 {@code ItemStack#canPerformAction}；这些成员不在原版字节里，本宿主没有，因此带码抛。**不返回 {@code null}**：{@code null} 的语义是「这次改造不成立」，会让模组以为工具无效。
     *
     * @throws UnsupportedOperationException 恒抛：{@code BLOCK_EXTENSION_UNIMPLEMENTED: IForgeBlock#getToolModifiedState}（工具改造表（AxeItem/ShovelItem 静态表）不在原版字节里）
     */
    default net.minecraft.class_2680 getToolModifiedState(
            net.minecraft.class_2680 state,
            net.minecraft.class_1838 context,
            ToolAction toolAction,
            boolean simulate) {
        throw unimplemented("getToolModifiedState", "工具改造表（AxeItem/ShovelItem 静态表）不在原版字节里");
    }

    /**
     * 上游：状态是 {@code Blocks.SCAFFOLDING}。
     */
    default boolean isScaffolding(
            net.minecraft.class_2680 state,
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1309 entity) {
        return state.method_27852(net.minecraft.class_2246.field_16492);
    }

    /**
     * 上游：红石块恒连接；中继器按朝向（正反）；侦测器按输出面；其余看 {@code canConnectRedstone} 属性。
     */
    default boolean canConnectRedstone(
            net.minecraft.class_2680 state,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2350 direction) {
        if (state.method_27852(net.minecraft.class_2246.field_10091))
         {
         return true;
         }
         else if (state.method_27852(net.minecraft.class_2246.field_10450))
         {
         net.minecraft.class_2350 facing = state.method_11654(net.minecraft.class_2462.field_11177);
         return facing == direction || facing.method_10153() == direction;
         }
         else if (state.method_27852(net.minecraft.class_2246.field_10282))
         {
         return direction == state.method_11654(net.minecraft.class_2426.field_10927);
         }
         else
         {
         return state.method_26219() && direction != null;
         }
    }

    /**
     * 上游默认 {@code false}：不隐藏邻居面。
     */
    default boolean hidesNeighborFace(
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2680 state,
            net.minecraft.class_2680 neighborState,
            net.minecraft.class_2350 dir) {
        return false;
    }

    /**
     * 本方块是否允许邻方块把它接触的面剔除掉（客户端渲染判定）。
     *
     * <p>上游在服务端恒 {@code true}、客户端查渲染层数据集（{@code ForgeHooksClient#isBlockInSolidLayer}）；本宿主没有那块数据集，恒 {@code true} 会让客户端剔除掉不该剔的面，因此带码抛。
     *
     * @throws UnsupportedOperationException 恒抛：{@code BLOCK_EXTENSION_UNIMPLEMENTED: IForgeBlock#supportsExternalFaceHiding}（客户端渲染层数据集本宿主未承载）
     */
    default boolean supportsExternalFaceHiding(net.minecraft.class_2680 state) {
        throw unimplemented("supportsExternalFaceHiding", "客户端渲染层数据集本宿主未承载");
    }

    /**
     * 上游空实现：状态变化并更新完邻居之后调用，方块默认不做额外计算（模组覆写才有行为）。
     */
    default void onBlockStateChange(
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2680 oldState,
            net.minecraft.class_2680 newState) {
        // 上游默认空实现。
    }

    /**
     * 本方块能否被该流体润湿（耕地含水、海绵吸水、珊瑚存活这类「润湿」判定）。
     *
     * <p>上游转给流体状态的 {@code canHydrate}，那一层要 {@code IForgeFluidState}/{@code FluidType}（尚未承载）；因此带码抛，不返回 {@code false}。
     *
     * @throws UnsupportedOperationException 恒抛：{@code BLOCK_EXTENSION_UNIMPLEMENTED: IForgeBlock#canBeHydrated}（流体侧（IForgeFluidState/FluidType）尚未承载）
     */
    default boolean canBeHydrated(
            net.minecraft.class_2680 state,
            net.minecraft.class_1922 getter,
            net.minecraft.class_2338 pos,
            net.minecraft.class_3610 fluid,
            net.minecraft.class_2338 fluidPos) {
        throw unimplemented("canBeHydrated", "流体侧（IForgeFluidState/FluidType）尚未承载");
    }

    /**
     * 上游默认返回传进来的默认色；模组方块覆写它按位置给色。
     */
    default net.minecraft.class_3620 getMapColor(
            net.minecraft.class_2680 state,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_3620 defaultColor) {
        return defaultColor;
    }

    /**
     * 上游默认返回状态自己；模组方块覆写它让别的方块看起来像自己。
     */
    default net.minecraft.class_2680 getAppearance(
            net.minecraft.class_2680 state,
            net.minecraft.class_1920 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2350 side,
            net.minecraft.class_2680 queryState,
            net.minecraft.class_2338 queryPos) {
        return state;
    }

    /**
     * 上游默认 {@code null}＝用方块 {@code Properties} 里的值；模组覆写它按状态给。
     */
    default net.minecraft.class_3619 getPistonPushReaction(net.minecraft.class_2680 state) {
        return null;
    }

    /** 本宿主没承载这一步时唯一的出口：带码、带成员名、带原因，绝不返回假值。 */
    private static UnsupportedOperationException unimplemented(String member, String why) {
        return new UnsupportedOperationException(
                "BLOCK_EXTENSION_UNIMPLEMENTED: IForgeBlock#" + member + " —— " + why);
    }

    /**
     * Forge 用 AT 把 {@code FireBlock#getBurnOdds} / {@code getIgniteOdds} 加宽成 {@code public}
     * （见 {@code host/at/forge-47.4.28.cfg}）。我们的运行期字节若没被那条 AT 加宽，直接调会以
     * {@code IllegalAccessError} 崩在玩家那里——无码、无法归因。所以调用前先判可访问性，
     * 不可访问就走带码出口。**这是判据，不是保险**：把一次无法归因的崩溃换成一行可归因的拒绝。
     *
     * <p>用 {@code getMethods()} 而不是 {@code getDeclaredMethod()}：前者只列 public 成员、不抛异常，
     * 正好就是「运行期是不是 public」这个问题本身；后者要靠 catch 兜异常，那会变成一条以默认值收尾的
     * 静默分支（SC002/SC004）。
     */
    private static boolean fireOddsArePublic() {
        return fireHomonymIsPublic("method_10190") && fireHomonymIsPublic("method_10191");
    }

    /** {@code class_2358}（{@code FireBlock}）里有没有一个 public、且带 {@code (BlockState)} 的同名方法。 */
    private static boolean fireHomonymIsPublic(String name) {
        java.lang.Class<?> owner = net.minecraft.class_2358.class;
        for (java.lang.reflect.Method method : owner.getMethods()) {
            if (method.getDeclaringClass() == owner && method.getName().equals(name)
                    && java.util.Arrays.equals(method.getParameterTypes(),
                            new java.lang.Class<?>[] {net.minecraft.class_2680.class})) {
                return true;
            }
        }
        return false;
    }
}
