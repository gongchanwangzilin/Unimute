package net.minecraftforge.common.extensions;

import java.util.function.BiPredicate;
import net.minecraft.class_1297;
import net.minecraftforge.fluids.FluidType;

/**
 * Forge 给 {@code Entity} 加的扩展接口（对标 Forge 1.20.1-47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeEntity}）。
 *
 * <p><b>为什么它是接口而不是原版类上的补丁成员</b>：模组字节里对 {@code Mob#getStepHeight()}、
 * {@code Entity#shouldRiderSit()}、{@code Mob#canSwimInFluidType(FluidType)} 的调用，owner 写的是接收者的
 * <b>静态类型</b>（{@code Mob}/{@code Entity}），解析会沿父类链找到真正声明处。Forge 的做法就是让
 * {@code Entity} 实现本接口——接口注入表里已有 {@code class_1297 → IForgeEntity} 这一行，所以这里的
 * {@code default} 一旦存在，那些调用就能解析，不需要往原版类里补任何成员。
 *
 * <p><b>语义来源：47.4.28 universal jar 的字节码原文</b>（不是仓库分支源码；两者在 {@code getStepHeight}
 * 一处已经确认过一致）。逐条：
 * <ul>
 *   <li>{@link #shouldRiderSit()}：{@code iconst_1 / ireturn}，恒 {@code true}；</li>
 *   <li>{@link #canSwimInFluidType(FluidType)}：{@code type.canSwim(self())}；</li>
 *   <li>{@link #getStepHeight()}：{@code float vanillaStep = self().maxUpStep();} 之后若 {@code self()} 是
 *       {@code LivingEntity} 且拿得到 {@code ForgeMod.STEP_HEIGHT_ADDITION} 属性实例，返回
 *       {@code Math.max(0, vanillaStep + value)}，否则返回 {@code vanillaStep}；</li>
 *   <li>{@link #isInFluidType(FluidType)}：{@code getFluidTypeHeight(type) > 0.0D}；</li>
 *   <li>{@link #isInFluidType(BiPredicate)}：转调两参版，{@code forAllTypes = false}；</li>
 *   <li>两参版 {@code isInFluidType}：对实体记的「流体类型 → 高度」表做 {@code allMatch}/{@code anyMatch}。</li>
 * </ul>
 *
 * <p><b>两处如实说明的边界（不是编造，是把上游的空状态算出来）</b>：
 * <ol>
 *   <li>{@code getStepHeight()}：我们没有注册 Forge 的属性族（{@code ForgeMod.STEP_HEIGHT_ADDITION} 不存在），
 *       而上游在「属性实例取不到」时自己就返回 {@code vanillaStep}——所以这里直接返回
 *       {@code self().maxUpStep()}，与上游在该状态下的取值逐位相同。**属性加成这一档是能力缺口**，
 *       走廊高度不会因为模组调高属性而变化；这一点记在这里，不装成实现过。</li>
 *   <li>{@code getFluidTypeHeight()}：上游是抽象方法，由补丁面的 {@code Entity} 用
 *       {@code forgeFluidTypeHeight} 表实现；我们还没承载流体高度追踪，所以这张表恒空——空表上
 *       {@code > 0} 的答案就是 {@code false}，{@code allMatch} 是 {@code true}、{@code anyMatch} 是
 *       {@code false}。三种结果都是**上游公式在空表上的取值**，不是随手给的默认值。</li>
 * </ol>
 *
 * <p><b>没声明的成员</b>（{@code getEyeInFluidType}、{@code getMaxHeightFluidType}、{@code isPushedByFluid}、
 * {@code getFluidMotionScale} 等）需要流体高度表或流体物理循环，这一批不写：缺成员得到的是
 * {@code NoSuchMethodError}（指向我们没做），比返回假值诚实。
 */
public interface IForgeEntity {

    /** 上游 {@code default Entity self()}：把 {@code this} 收回具体类型。 */
    @SuppressWarnings("unchecked")
    default class_1297 self() {
        return (class_1297) (Object) this;
    }

    /** 乘客是不是坐着的（上游恒 {@code true}，由 {@code LivingEntity} 等子类覆写）。 */
    default boolean shouldRiderSit() {
        return true;
    }

    /**
     * 实体能直接迈上去的高度（格）。
     *
     * <p>上游 = {@code max(0, 原版 maxUpStep + STEP_HEIGHT_ADDITION 属性值)}；我们没有属性族，
     * 上游在取不到属性实例时的回落值就是原版那一份，见类注释第 1 条边界的说明。
     */
    default float getStepHeight() {
        return self().method_49476();
    }

    /** 这种流体里能不能游泳：转调流体自己的判定（上游同一调用）。 */
    default boolean canSwimInFluidType(FluidType type) {
        return type.canSwim(self());
    }

    /**
     * 实体浸在某类流体里的高度；{@code 0} 表示不在里面。
     *
     * <p>上游由补丁面的 {@code Entity} 实现（读 {@code forgeFluidTypeHeight}）；我们的流体高度追踪还没落地，
     * 表恒空，因此恒 {@code 0}——理由与后果见类注释第 2 条。
     */
    default double getFluidTypeHeight(FluidType type) {
        return 0.0D;
    }

    /** 是否浸在这类流体里（上游：高度 {@code > 0}）。 */
    default boolean isInFluidType(FluidType type) {
        return getFluidTypeHeight(type) > 0.0D;
    }

    /** 是否有任一（两参版语义下的任一）流体满足条件。 */
    default boolean isInFluidType(BiPredicate<FluidType, Double> predicate) {
        return isInFluidType(predicate, false);
    }

    /**
     * 实体所在流体是否满足条件。
     *
     * <p>上游对「流体类型 → 高度」表做 {@code allMatch}（{@code forAllTypes}）或 {@code anyMatch}。
     * 空表上这两个的取值分别是 {@code true} 与 {@code false}，所以这里直接返回 {@code forAllTypes}。
     */
    default boolean isInFluidType(BiPredicate<FluidType, Double> predicate, boolean forAllTypes) {
        return forAllTypes;
    }
}
