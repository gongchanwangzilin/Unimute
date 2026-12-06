package net.minecraftforge.common.extensions;

import java.util.Optional;
import java.util.function.BiConsumer;
import net.minecraft.class_1920;
import net.minecraft.class_1922;
import net.minecraft.class_1927;
import net.minecraft.class_1936;
import net.minecraft.class_1937;
import net.minecraft.class_2338;
import net.minecraft.class_2350;
import net.minecraft.class_239;
import net.minecraft.class_243;
import net.minecraft.class_2470;
import net.minecraft.class_2498;
import net.minecraft.class_2680;
import net.minecraft.class_3610;
import net.minecraft.class_4538;
import net.minecraft.class_4643;
import net.minecraft.class_7;
import net.minecraft.class_8235;
import net.minecraft.class_5819;
import net.minecraft.class_1297;
import net.minecraft.class_1299;
import net.minecraft.class_1308;
import net.minecraft.class_1309;
import net.minecraft.class_1317;
import net.minecraft.class_1657;
import net.minecraft.class_1799;
import net.minecraft.class_1838;
import net.minecraft.class_1920;
import net.minecraft.class_3218;
import net.minecraftforge.common.IPlantable;
import net.minecraftforge.common.ToolAction;

/**
 * Forge 给 {@code BlockState} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeBlockState}）。
 *
 * <p><b>这个接口为什么存在</b>：模组写的 {@code state.getFriction(level, pos, entity)}、{@code state.getExpDrop(…)}
 * 不是原版 {@code BlockState} 上的成员，而是 Forge 让 {@code BlockState} 实现的接口里的 {@code default}。
 * 我们不改原版字节里的成员表（那会和原版已有成员撞），所以形态是：**接口在这里，接收者由
 * {@code dev.unimute.host.InterfaceInjection} 在定义期补 {@code interfaces}**——注入表把
 * {@code class_2680} 与这里对上，缺这个类就是第十三轮真实启动的
 * {@code NoClassDefFoundError: …IForgeBlockState}。
 *
 * <p><b>依据</b>：上游 sources（{@code forge-1.20.1-47.4.28-sources.jar}，只作阅读依据）逐个成员抄写，
 * 类名与成员名经 {@code libs/maps} 的 Tiny 表机械翻成 intermediary；声明面与 universal jar 的成员表逐条对齐
 * （52 条方法，缺一条这里就编不过）。
 *
 * <p><b>语义</b>：这一层<b>全部是转交</b>——每个 {@code default} 的字节码都是
 * {@code self().getBlock().<同名>(self(), …)}，真正的行为在 {@link IForgeBlock}。所以这里不重算、不返回默认值；
 * 参数顺序照上游抄（{@link #hidesNeighborFace}、{@link #onBlockStateChange} 的 {@code self()} 位置与声明不同）。
 *
 * <p><b>会抛的成员</b>：{@link #getToolModifiedState}（上游先问 {@code ForgeEventFactory.onToolUse} 事件，
 * 本宿主还没有事件工厂）自己带码抛；{@link #canBeHydrated}、{@link #supportsExternalFaceHiding}
 * 转交到的 {@link IForgeBlock} 成员带码抛。三条都是 {@code BLOCK_EXTENSION_UNIMPLEMENTED}，一律不返回假值。
 */
public interface IForgeBlockState {

    /** 上游 {@code private BlockState self()}：{@code (BlockState)this}。 */
    @SuppressWarnings("unchecked")
    private class_2680 self() {
        return (class_2680) (Object) this;
    }

    /** 本宿主没承载这一步时唯一的出口：带码、带成员名、带原因，绝不返回假值。 */
    private static UnsupportedOperationException unimplemented(String member, String why) {
        return new UnsupportedOperationException(
                "BLOCK_EXTENSION_UNIMPLEMENTED: IForgeBlockState#" + member + " —— " + why);
    }

    /**
     * 上游 {@code self().getBlock().getFriction(self(), …)}：滑度只有方块那一侧知道，这里只转交。
     */
    default float getFriction(
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1297 entity) {
        return ((IForgeBlock) (Object) self().method_26204()).getFriction(self(), level, pos, entity);
    }

    /**
     * 上游 {@code self().getBlock().getLightEmission(…)}：转给 {@link IForgeBlock#getLightEmission} 的同名默认实现，本接口不重算。
     */
    default int getLightEmission(net.minecraft.class_1922 level, net.minecraft.class_2338 pos) {
        return ((IForgeBlock) (Object) self().method_26204()).getLightEmission(self(), level, pos);
    }

    /**
     * 上游 {@code self().getBlock().isLadder(…)}：转给 {@link IForgeBlock#isLadder} 的同名默认实现，本接口不重算。
     */
    default boolean isLadder(
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1309 entity) {
        return ((IForgeBlock) (Object) self().method_26204()).isLadder(self(), level, pos, entity);
    }

    /**
     * 上游 {@code self().getBlock().canHarvestBlock(…)}：转给 {@link IForgeBlock#canHarvestBlock} 的同名默认实现，本接口不重算。
     */
    default boolean canHarvestBlock(
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1657 player) {
        return ((IForgeBlock) (Object) self().method_26204()).canHarvestBlock(self(), level, pos, player);
    }

    /**
     * 上游 {@code self().getBlock().onDestroyedByPlayer(…)}：转给 {@link IForgeBlock#onDestroyedByPlayer} 的同名默认实现，本接口不重算。
     */
    default boolean onDestroyedByPlayer(
            net.minecraft.class_1937 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1657 player,
            boolean willHarvest,
            net.minecraft.class_3610 fluid) {
        return ((IForgeBlock) (Object) self().method_26204()).onDestroyedByPlayer(self(), level, pos, player, willHarvest, fluid);
    }

    /**
     * 上游 {@code self().getBlock().isBed(…)}：转给 {@link IForgeBlock#isBed} 的同名默认实现，本接口不重算。
     */
    default boolean isBed(
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1309 sleeper) {
        return ((IForgeBlock) (Object) self().method_26204()).isBed(self(), level, pos, sleeper);
    }

    /**
     * 上游 {@code self().getBlock().isValidSpawn(…)}：转给 {@link IForgeBlock#isValidSpawn} 的同名默认实现，本接口不重算。
     */
    default boolean isValidSpawn(
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1317.class_1319 type,
            net.minecraft.class_1299<?> entityType) {
        return ((IForgeBlock) (Object) self().method_26204()).isValidSpawn(self(), level, pos, type, entityType);
    }

    /**
     * 上游 {@code self().getBlock().getRespawnPosition(…)}：转给 {@link IForgeBlock#getRespawnPosition} 的同名默认实现，本接口不重算。
     */
    default Optional<net.minecraft.class_243> getRespawnPosition(
            net.minecraft.class_1299<?> type,
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos,
            float orientation,
            net.minecraft.class_1309 entity) {
        return ((IForgeBlock) (Object) self().method_26204()).getRespawnPosition(self(), type, level, pos, orientation, entity);
    }

    /**
     * 上游 {@code self().getBlock().setBedOccupied(…)}：转给 {@link IForgeBlock#setBedOccupied} 的同名默认实现，本接口不重算。
     */
    default void setBedOccupied(
            net.minecraft.class_1937 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1309 sleeper,
            boolean occupied) {
        ((IForgeBlock) (Object) self().method_26204()).setBedOccupied(self(), level, pos, sleeper, occupied);
    }

    /**
     * 上游 {@code self().getBlock().getBedDirection(…)}：转给 {@link IForgeBlock#getBedDirection} 的同名默认实现，本接口不重算。
     */
    default net.minecraft.class_2350 getBedDirection(net.minecraft.class_4538 level, net.minecraft.class_2338 pos) {
        return ((IForgeBlock) (Object) self().method_26204()).getBedDirection(self(), level, pos);
    }

    /**
     * 上游 {@code self().getBlock().getExplosionResistance(…)}：转给 {@link IForgeBlock#getExplosionResistance} 的同名默认实现，本接口不重算。
     */
    default float getExplosionResistance(
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1927 explosion) {
        return ((IForgeBlock) (Object) self().method_26204()).getExplosionResistance(self(), level, pos, explosion);
    }

    /**
     * 上游把 {@code self()} 作为第一个实参交给方块（创造模式取方块用的是状态，不是方块本身）。
     */
    default net.minecraft.class_1799 getCloneItemStack(
            net.minecraft.class_239 target,
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1657 player) {
        return ((IForgeBlock) (Object) self().method_26204()).getCloneItemStack(self(), target, level, pos, player);
    }

    /**
     * 上游 {@code self().getBlock().addLandingEffects(…)}：转给 {@link IForgeBlock#addLandingEffects} 的同名默认实现，本接口不重算。
     */
    default boolean addLandingEffects(
            net.minecraft.class_3218 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2680 state2,
            net.minecraft.class_1309 entity,
            int numberOfParticles) {
        return ((IForgeBlock) (Object) self().method_26204()).addLandingEffects(self(), level, pos, state2, entity, numberOfParticles);
    }

    /**
     * 上游 {@code self().getBlock().addRunningEffects(…)}：转给 {@link IForgeBlock#addRunningEffects} 的同名默认实现，本接口不重算。
     */
    default boolean addRunningEffects(
            net.minecraft.class_1937 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1297 entity) {
        return ((IForgeBlock) (Object) self().method_26204()).addRunningEffects(self(), level, pos, entity);
    }

    /**
     * 上游 {@code self().getBlock().canSustainPlant(…)}：转给 {@link IForgeBlock#canSustainPlant} 的同名默认实现，本接口不重算。
     */
    default boolean canSustainPlant(
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2350 facing,
            IPlantable plantable) {
        return ((IForgeBlock) (Object) self().method_26204()).canSustainPlant(self(), level, pos, facing, plantable);
    }

    /**
     * 上游 {@code self().getBlock().onTreeGrow(…)}：转给 {@link IForgeBlock#onTreeGrow} 的同名默认实现，本接口不重算。
     */
    default boolean onTreeGrow(
            net.minecraft.class_4538 level,
            BiConsumer<net.minecraft.class_2338, net.minecraft.class_2680> placeFunction,
            net.minecraft.class_5819 randomSource,
            net.minecraft.class_2338 pos,
            net.minecraft.class_4643 config) {
        return ((IForgeBlock) (Object) self().method_26204()).onTreeGrow(self(), level, placeFunction, randomSource, pos, config);
    }

    /**
     * 上游 {@code self().getBlock().isFertile(…)}：转给 {@link IForgeBlock#isFertile} 的同名默认实现，本接口不重算。
     */
    default boolean isFertile(net.minecraft.class_1922 level, net.minecraft.class_2338 pos) {
        return ((IForgeBlock) (Object) self().method_26204()).isFertile(self(), level, pos);
    }

    /**
     * 上游 {@code self().getBlock().isConduitFrame(…)}：转给 {@link IForgeBlock#isConduitFrame} 的同名默认实现，本接口不重算。
     */
    default boolean isConduitFrame(
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2338 conduit) {
        return ((IForgeBlock) (Object) self().method_26204()).isConduitFrame(self(), level, pos, conduit);
    }

    /**
     * 上游 {@code self().getBlock().isPortalFrame(…)}：转给 {@link IForgeBlock#isPortalFrame} 的同名默认实现，本接口不重算。
     */
    default boolean isPortalFrame(net.minecraft.class_1922 level, net.minecraft.class_2338 pos) {
        return ((IForgeBlock) (Object) self().method_26204()).isPortalFrame(self(), level, pos);
    }

    /**
     * 上游 {@code self().getBlock().getExpDrop(self(), …)}：经验掉落走方块那一侧的真实委托，**不在这里返回默认值**。{@link IForgeBlock#getExpDrop} 的默认值是 0，那是上游给方块的默认，不是这里该编的数。
     */
    default int getExpDrop(
            net.minecraft.class_4538 level,
            net.minecraft.class_5819 randomSource,
            net.minecraft.class_2338 pos,
            int fortuneLevel,
            int silkTouchLevel) {
        return ((IForgeBlock) (Object) self().method_26204()).getExpDrop(self(), level, randomSource, pos, fortuneLevel, silkTouchLevel);
    }

    /**
     * 上游 {@code self().getBlock().rotate(…)}：转给 {@link IForgeBlock#rotate} 的同名默认实现，本接口不重算。
     */
    default net.minecraft.class_2680 rotate(
            net.minecraft.class_1936 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2470 direction) {
        return ((IForgeBlock) (Object) self().method_26204()).rotate(self(), level, pos, direction);
    }

    /**
     * 上游 {@code self().getBlock().getEnchantPowerBonus(…)}：转给 {@link IForgeBlock#getEnchantPowerBonus} 的同名默认实现，本接口不重算。
     */
    default float getEnchantPowerBonus(net.minecraft.class_4538 level, net.minecraft.class_2338 pos) {
        return ((IForgeBlock) (Object) self().method_26204()).getEnchantPowerBonus(self(), level, pos);
    }

    /**
     * 上游 {@code self().getBlock().onNeighborChange(…)}：转给 {@link IForgeBlock#onNeighborChange} 的同名默认实现，本接口不重算。
     */
    default void onNeighborChange(
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2338 neighbor) {
        ((IForgeBlock) (Object) self().method_26204()).onNeighborChange(self(), level, pos, neighbor);
    }

    /**
     * 上游 {@code self().getBlock().shouldCheckWeakPower(…)}：转给 {@link IForgeBlock#shouldCheckWeakPower} 的同名默认实现，本接口不重算。
     */
    default boolean shouldCheckWeakPower(
            net.minecraft.class_8235 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2350 side) {
        return ((IForgeBlock) (Object) self().method_26204()).shouldCheckWeakPower(self(), level, pos, side);
    }

    /**
     * 上游 {@code self().getBlock().getWeakChanges(…)}：转给 {@link IForgeBlock#getWeakChanges} 的同名默认实现，本接口不重算。
     */
    default boolean getWeakChanges(net.minecraft.class_4538 level, net.minecraft.class_2338 pos) {
        return ((IForgeBlock) (Object) self().method_26204()).getWeakChanges(self(), level, pos);
    }

    /**
     * 上游 {@code self().getBlock().getSoundType(…)}：转给 {@link IForgeBlock#getSoundType} 的同名默认实现，本接口不重算。
     */
    default net.minecraft.class_2498 getSoundType(
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1297 entity) {
        return ((IForgeBlock) (Object) self().method_26204()).getSoundType(self(), level, pos, entity);
    }

    /**
     * 上游 {@code self().getBlock().getBeaconColorMultiplier(…)}：转给 {@link IForgeBlock#getBeaconColorMultiplier} 的同名默认实现，本接口不重算。
     */
    default float[] getBeaconColorMultiplier(
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2338 beacon) {
        return ((IForgeBlock) (Object) self().method_26204()).getBeaconColorMultiplier(self(), level, pos, beacon);
    }

    /**
     * 上游 {@code self().getBlock().getStateAtViewpoint(…)}：转给 {@link IForgeBlock#getStateAtViewpoint} 的同名默认实现，本接口不重算。
     */
    default net.minecraft.class_2680 getStateAtViewpoint(
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_243 viewpoint) {
        return ((IForgeBlock) (Object) self().method_26204()).getStateAtViewpoint(self(), level, pos, viewpoint);
    }

    /**
     * 上游转给 {@link IForgeBlock#isSlimeBlock}（无参版本在状态这一侧，因为调用方手上只有状态）。
     */
    default boolean isSlimeBlock() {
        return ((IForgeBlock) (Object) self().method_26204()).isSlimeBlock(self());
    }

    /**
     * 上游转给 {@link IForgeBlock#isStickyBlock}。
     */
    default boolean isStickyBlock() {
        return ((IForgeBlock) (Object) self().method_26204()).isStickyBlock(self());
    }

    /**
     * 上游 {@code self().getBlock().canStickTo(…)}：转给 {@link IForgeBlock#canStickTo} 的同名默认实现，本接口不重算。
     */
    default boolean canStickTo(net.minecraft.class_2680 other) {
        return ((IForgeBlock) (Object) self().method_26204()).canStickTo(self(), other);
    }

    /**
     * 上游 {@code self().getBlock().getFlammability(…)}：转给 {@link IForgeBlock#getFlammability} 的同名默认实现，本接口不重算。
     */
    default int getFlammability(
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2350 face) {
        return ((IForgeBlock) (Object) self().method_26204()).getFlammability(self(), level, pos, face);
    }

    /**
     * 上游 {@code self().getBlock().isFlammable(…)}：转给 {@link IForgeBlock#isFlammable} 的同名默认实现，本接口不重算。
     */
    default boolean isFlammable(
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2350 face) {
        return ((IForgeBlock) (Object) self().method_26204()).isFlammable(self(), level, pos, face);
    }

    /**
     * 上游 {@code self().getBlock().onCaughtFire(…)}：转给 {@link IForgeBlock#onCaughtFire} 的同名默认实现，本接口不重算。
     */
    default void onCaughtFire(
            net.minecraft.class_1937 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2350 face,
            net.minecraft.class_1309 igniter) {
        ((IForgeBlock) (Object) self().method_26204()).onCaughtFire(self(), level, pos, face, igniter);
    }

    /**
     * 上游 {@code self().getBlock().getFireSpreadSpeed(…)}：转给 {@link IForgeBlock#getFireSpreadSpeed} 的同名默认实现，本接口不重算。
     */
    default int getFireSpreadSpeed(
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2350 face) {
        return ((IForgeBlock) (Object) self().method_26204()).getFireSpreadSpeed(self(), level, pos, face);
    }

    /**
     * 上游 {@code self().getBlock().isFireSource(…)}：转给 {@link IForgeBlock#isFireSource} 的同名默认实现，本接口不重算。
     */
    default boolean isFireSource(
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2350 side) {
        return ((IForgeBlock) (Object) self().method_26204()).isFireSource(self(), level, pos, side);
    }

    /**
     * 上游 {@code self().getBlock().canEntityDestroy(…)}：转给 {@link IForgeBlock#canEntityDestroy} 的同名默认实现，本接口不重算。
     */
    default boolean canEntityDestroy(
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1297 entity) {
        return ((IForgeBlock) (Object) self().method_26204()).canEntityDestroy(self(), level, pos, entity);
    }

    /**
     * 上游转给 {@link IForgeBlock#isBurning}：方块那一侧按「是不是火」判断，不是按状态属性。
     */
    default boolean isBurning(net.minecraft.class_1922 level, net.minecraft.class_2338 pos) {
        return ((IForgeBlock) (Object) self().method_26204()).isBurning(self(), level, pos);
    }

    /**
     * 返回 {@code null} 表示「按原版行为」。
     */
    default net.minecraft.class_7 getBlockPathType(
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1308 mob) {
        return ((IForgeBlock) (Object) self().method_26204()).getBlockPathType(self(), level, pos, mob);
    }

    /**
     * 返回 {@code null} 表示「按原版行为」。
     */
    default net.minecraft.class_7 getAdjacentBlockPathType(
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1308 mob,
            net.minecraft.class_7 originalType) {
        return ((IForgeBlock) (Object) self().method_26204()).getAdjacentBlockPathType(self(), level, pos, mob, originalType);
    }

    /**
     * 上游 {@code self().getBlock().canDropFromExplosion(…)}：转给 {@link IForgeBlock#canDropFromExplosion} 的同名默认实现，本接口不重算。
     */
    default boolean canDropFromExplosion(
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1927 explosion) {
        return ((IForgeBlock) (Object) self().method_26204()).canDropFromExplosion(self(), level, pos, explosion);
    }

    /**
     * 上游 {@code self().getBlock().onBlockExploded(…)}：转给 {@link IForgeBlock#onBlockExploded} 的同名默认实现，本接口不重算。
     */
    default void onBlockExploded(
            net.minecraft.class_1937 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1927 explosion) {
        ((IForgeBlock) (Object) self().method_26204()).onBlockExploded(self(), level, pos, explosion);
    }

    /**
     * 上游 {@code self().getBlock().collisionExtendsVertically(…)}：转给 {@link IForgeBlock#collisionExtendsVertically} 的同名默认实现，本接口不重算。
     */
    default boolean collisionExtendsVertically(
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_1297 collidingEntity) {
        return ((IForgeBlock) (Object) self().method_26204()).collisionExtendsVertically(self(), level, pos, collidingEntity);
    }

    /**
     * 上游 {@code self().getBlock().shouldDisplayFluidOverlay(…)}：转给 {@link IForgeBlock#shouldDisplayFluidOverlay} 的同名默认实现，本接口不重算。
     */
    default boolean shouldDisplayFluidOverlay(
            net.minecraft.class_1920 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_3610 fluidState) {
        return ((IForgeBlock) (Object) self().method_26204()).shouldDisplayFluidOverlay(self(), level, pos, fluidState);
    }

    /**
     * 工具改造链（斧削皮/铲压路/锄耕地）的实现在 {@link IForgeBlock#getToolModifiedState}，本宿主尚未承载，那里带码抛。
     *
     * <p>上游先问事件（{@code ForgeEventFactory.onToolUse}，模组可整场改判），事件没改才转给方块那一侧的工具改造表；两半本宿主都没有承载（{@code net.minecraftforge.event.ForgeEventFactory} 还没有，工具改造表见 {@link IForgeBlock#getToolModifiedState}），因此带码抛。**不返回 {@code self()}**：那等于替模组回答「这次改造不成立」。
     *
     * @throws UnsupportedOperationException 恒抛：{@code BLOCK_EXTENSION_UNIMPLEMENTED: IForgeBlockState#getToolModifiedState}（事件 {@code ForgeEventFactory.onToolUse} 与工具改造表都未承载）
     */
    default net.minecraft.class_2680 getToolModifiedState(
            net.minecraft.class_1838 context,
            ToolAction toolAction,
            boolean simulate) {
        throw unimplemented("getToolModifiedState", "事件 {@code ForgeEventFactory.onToolUse} 与工具改造表都未承载");
    }

    /**
     * 上游 {@code self().getBlock().isScaffolding(…)}：转给 {@link IForgeBlock#isScaffolding} 的同名默认实现，本接口不重算。
     */
    default boolean isScaffolding(net.minecraft.class_1309 entity) {
        return ((IForgeBlock) (Object) self().method_26204()).isScaffolding(self(), entity.method_37908(), entity.method_24515(), entity);
    }

    /**
     * 上游 {@code self().getBlock().canRedstoneConnectTo(…)}：转给 {@link IForgeBlock#canRedstoneConnectTo} 的同名默认实现，本接口不重算。
     */
    default boolean canRedstoneConnectTo(
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2350 direction) {
        return ((IForgeBlock) (Object) self().method_26204()).canConnectRedstone(self(), level, pos, direction);
    }

    /**
     * 注意实参顺序：上游在这里把 {@code self()} 放在第三个位置（{@code level, pos, self(), neighborState, dir}），与接口声明顺序不同，照上游抄。
     */
    default boolean hidesNeighborFace(
            net.minecraft.class_1922 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2680 neighborState,
            net.minecraft.class_2350 dir) {
        return ((IForgeBlock) (Object) self().method_26204()).hidesNeighborFace(level, pos, self(), neighborState, dir);
    }

    /**
     * 上游在服务端恒 {@code true}、客户端查渲染层；本宿主没有渲染层数据集，见 {@link IForgeBlock#supportsExternalFaceHiding}，那里带码抛。
     */
    default boolean supportsExternalFaceHiding() {
        return ((IForgeBlock) (Object) self().method_26204()).supportsExternalFaceHiding(self());
    }

    /**
     * 上游空实现：方块在状态变化后默认不做额外计算（模组覆写才有行为）。
     */
    default void onBlockStateChange(
            net.minecraft.class_4538 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2680 oldState) {
        ((IForgeBlock) (Object) self().method_26204()).onBlockStateChange(level, pos, oldState, self());
    }

    /**
     * 本宿主尚未承载流体侧的地形查询（{@code IForgeFluidState}/{@code FluidType} 链），见 {@link IForgeBlock#canBeHydrated}：那里带码抛，不返回假值。
     */
    default boolean canBeHydrated(
            net.minecraft.class_1922 getter,
            net.minecraft.class_2338 pos,
            net.minecraft.class_3610 fluid,
            net.minecraft.class_2338 fluidPos) {
        return ((IForgeBlock) (Object) self().method_26204()).canBeHydrated(self(), getter, pos, fluid, fluidPos);
    }

    /**
     * 上游 {@code self().getBlock().getAppearance(…)}：转给 {@link IForgeBlock#getAppearance} 的同名默认实现，本接口不重算。
     */
    default net.minecraft.class_2680 getAppearance(
            net.minecraft.class_1920 level,
            net.minecraft.class_2338 pos,
            net.minecraft.class_2350 side,
            net.minecraft.class_2680 queryState,
            net.minecraft.class_2338 queryPos) {
        return ((IForgeBlock) (Object) self().method_26204()).getAppearance(self(), level, pos, side, queryState, queryPos);
    }
}
