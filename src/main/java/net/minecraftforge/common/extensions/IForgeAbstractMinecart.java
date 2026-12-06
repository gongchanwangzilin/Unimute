package net.minecraftforge.common.extensions;

import net.minecraft.class_1297;
import net.minecraft.class_1688;
import net.minecraft.class_2338;
import net.minecraft.class_3481;
import net.minecraft.class_3532;

/**
 * Forge 给 {@code AbstractMinecart} 加的能力接口（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.extensions.IForgeAbstractMinecart}）。
 *
 * <p>模组的矿车子类直接 {@code implements IForgeAbstractMinecart}，或对任意矿车用
 * {@code (IForgeAbstractMinecart) cart} 收窄——所以**这个类本身缺失是硬崩**（`NoClassDefFoundError`），
 * 缺成员则只在调用点 `NoSuchMethodError`，两者都补。
 *
 * <p><b>依据</b>：universal jar 的 {@code javap -p -s -c}，每个 {@code default} 的体逐条照字节码：
 * <ul>
 *   <li>{@code self()} 是**接口私有方法**，体只有 {@code checkcast AbstractMinecart; areturn}；</li>
 *   <li>{@link #getCurrentRailPosition()}：取 {@code floor(x)/floor(y)/floor(z)} 建 BlockPos，若其下方是
 *       {@code BlockTags.RAILS} 方块则再下移一格（字节码 {@code m_14107_} 三次 → {@code BlockPos.<init>(III)}
 *       → {@code level.getBlockState(pos.below()).is(BlockTags.RAILS)} → 条件成立则 {@code pos = pos.below()}）；</li>
 *   <li>{@link #shouldDoRailFunctions()} 恒 {@code true}；{@link #getMaxCartSpeedOnRail()} 恒 {@code 1.2f}；
 *       {@link #getSlopeAdjustment()} 恒 {@code 0.0078125d}；{@link #getComparatorLevel()} 恒 {@code -1}；</li>
 *   <li>{@link #isPoweredCart()} / {@link #canBeRidden()} 读 {@code self().getMinecartType()} 与
 *       {@code Type.FURNACE} / {@code Type.RIDEABLE} 比较（引用相等，字节码是 {@code if_acmpne}）。</li>
 * </ul>
 *
 * <p><b>三个常量是常量池原值</b>：{@code 0.4f}、{@code -1.0f}、{@code 0.949999988079071d}
 * （第三个是 {@code 0.95f} 拓宽成 double 的精确值，照抄不复原成 0.95）。
 *
 * <p><b>谁读它</b>：模组的矿车类与 {@code ForgeHooks} 的轨道逻辑。仓内没有直接调用点是预期形态。
 */
public interface IForgeAbstractMinecart {

    float DEFAULT_MAX_SPEED_AIR_LATERAL = 0.4f;

    float DEFAULT_MAX_SPEED_AIR_VERTICAL = -1.0f;

    double DEFAULT_AIR_DRAG = 0.949999988079071d;

    /** 上游的接口私有方法：把自己收窄成矿车。 */
    private class_1688 self() {
        return (class_1688) (Object) this;
    }

    /**
     * 当前所处的轨道位置：脚下是轨道方块时取脚下方块，否则取自身所在方块。
     */
    default class_2338 getCurrentRailPosition() {
        int x = class_3532.method_15357(self().method_23317());
        int y = class_3532.method_15357(self().method_23318());
        int z = class_3532.method_15357(self().method_23321());
        class_2338 pos = new class_2338(x, y, z);
        class_1297 vehicle = self();
        if (vehicle.method_37908().method_8320(pos.method_10074()).method_26164(class_3481.field_15463)) {
            pos = pos.method_10074();
        }
        return pos;
    }

    double getMaxSpeedWithRail();

    void moveMinecartOnRail(class_2338 pos);

    boolean canUseRail();

    void setCanUseRail(boolean use);

    default boolean shouldDoRailFunctions() {
        return true;
    }

    default boolean isPoweredCart() {
        return self().method_7518() == class_1688.class_1689.field_7679;
    }

    default boolean canBeRidden() {
        return self().method_7518() == class_1688.class_1689.field_7674;
    }

    default float getMaxCartSpeedOnRail() {
        return 1.2f;
    }

    float getCurrentCartSpeedCapOnRail();

    void setCurrentCartSpeedCapOnRail(float value);

    float getMaxSpeedAirLateral();

    void setMaxSpeedAirLateral(float value);

    float getMaxSpeedAirVertical();

    void setMaxSpeedAirVertical(float value);

    double getDragAir();

    void setDragAir(double value);

    default double getSlopeAdjustment() {
        return 0.0078125d;
    }

    default int getComparatorLevel() {
        return -1;
    }
}
