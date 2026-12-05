package net.minecraftforge.common.extensions;

import net.minecraft.class_1688;
import net.minecraft.class_1696;
import net.minecraft.class_1922;
import net.minecraft.class_1937;
import net.minecraft.class_2338;
import net.minecraft.class_2768;
import net.minecraft.class_2680;

/**
 * Forge 给 {@code BaseRailBlock} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeBaseRailBlock}）。
 *
 * <p><b>为什么这个接口必须存在</b>：注入表把 {@code net.minecraft.class_2241}（{@code BaseRailBlock}）与这里对上。
 * 模组的自定义铁轨要回答轴那套问题：能不能拐弯、能不能上下坡、给矿车什么方向、最高速度多少、矿车经过时做什么。
 * 原版把这些写死在 {@code BaseRailBlock}/{@code RailState} 里，Forge 让方块自己回答。
 *
 * <p><b>依据</b>：上游 sources（{@code forge-1.20.1-47.4.28-sources.jar}，只作阅读依据）；
 * 类名/成员名经 {@code libs/maps} 的 Tiny 表机械翻成 intermediary，并按真实类型编译校验。
 * 声明面与 universal jar 的成员表对齐（4 条 default + 2 条上游抽象声明）。
 *
 * <p><b>两条上游抽象声明给了带码抛的 default</b>：{@link #isFlexibleRail} 与 {@link #getRailDirection}
 * 在上游没有方法体（实现在补丁后的 {@code BaseRailBlock} 及其子类里）。本宿主不做成员注入，所以这里给带码抛：
 * 抽象声明在运行期是 {@code AbstractMethodError}（无码、无成员名），带码抛能说清缺哪一格；
 * **不返回 {@code true}/{@code null}**——{@code null} 会被矿车当成「这条轨没方向」，{@code true} 会被当成
 * 「能拐弯」，**两种都是让「我们不知道」变成「模组按错前提走」，而这比直接抛更贵：抛了至少日志里有一行，
 * 错了什么都没有。**
 *
 * <p><b>会抛的成员</b>：{@link #isFlexibleRail}、{@link #getRailDirection}（理由同上）。
 */
public interface IForgeBaseRailBlock {

    /** 上游 {@code private BaseRailBlock self()}。 */
    @SuppressWarnings("unchecked")
    private net.minecraft.class_2241 self() {
        return (net.minecraft.class_2241) (Object) this;
    }

    /**
     * 这条铁轨能不能拐弯（放置逻辑用）。上游是抽象声明，见类注释。
     */
    default boolean isFlexibleRail(class_2680 state, class_1922 level, class_2338 pos) {
        throw new UnsupportedOperationException(
                "BLOCK_EXTENSION_UNIMPLEMENTED: IForgeBaseRailBlock#isFlexibleRail —— 上游声明为抽象、"
                        + "实现位于补丁后的 BaseRailBlock（本宿主无成员注入）");
    }

    /** 这条铁轨能不能上下坡；默认能。 */
    default boolean canMakeSlopes(class_2680 state, class_1922 level, class_2338 pos) {
        return true;
    }

    /**
     * 这条铁轨给矿车什么方向（可以借此做出菱形道岔与开关）。上游是抽象声明，见类注释。
     */
    default class_2768 getRailDirection(class_2680 state, class_1922 level, class_2338 pos, class_1688 cart) {
        throw new UnsupportedOperationException(
                "BLOCK_EXTENSION_UNIMPLEMENTED: IForgeBaseRailBlock#getRailDirection —— 上游声明为抽象、"
                        + "实现位于补丁后的 BaseRailBlock（本宿主无成员注入）");
    }

    /**
     * 这条铁轨在这一格允许的最高速度。
     *
     * <p>上游：动力矿车（{@code MinecartFurnace}）比普通矿车低（0.15/0.2 对 0.2/0.4），
     * 且「被推动」时比自走时低——两个分档都是上游原样。
     */
    default float getRailMaxSpeed(class_2680 state, class_1937 level, class_2338 pos, class_1688 cart) {
        if (cart instanceof class_1696) {
            return cart.method_5799() ? 0.15f : 0.2f;
        }
        return cart.method_5799() ? 0.2f : 0.4f;
    }

    /** 矿车经过这条铁轨时调用（每 tick 一次）；上游默认空实现。 */
    default void onMinecartPass(class_2680 state, class_1937 level, class_2338 pos, class_1688 cart) {
        // 上游默认空实现。
    }

    /** 这个铁轨形状对它合法吗；默认合法。 */
    default boolean isValidRailShape(class_2768 shape) {
        return true;
    }
}
