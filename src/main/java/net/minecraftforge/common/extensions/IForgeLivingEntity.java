package net.minecraftforge.common.extensions;

import net.minecraft.class_1309;
import net.minecraftforge.fluids.FluidType;

/**
 * Forge 给 {@code LivingEntity} 加的扩展接口（对标 Forge 1.20.1-47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeLivingEntity}）。
 *
 * <p>接口注入表里 {@code class_1309 → IForgeLivingEntity} 这一行**已经在**（`forge-interface-injection.tsv`），
 * 而本文件此前不存在——那会让加载期往 {@code LivingEntity} 的接口表里写一个取不到的名字。补上它同时修掉
 * 这一个潜在缺陷。
 *
 * <p><b>语义来源：47.4.28 universal jar 字节码</b>。上游覆写
 * {@code canSwimInFluidType} 只为多一档判断：
 * {@code if (type == ForgeMod.WATER_TYPE.get()) return !self().isSensitiveToWater(); else 走父接口}。
 * 我们没有 {@code ForgeMod.WATER_TYPE}（Forge 的流体族没承载，见 {@code ForgeMod} 的注释），
 * 所以那一档**不可能成立**，剩下的就是父接口那条 {@code type.canSwim(self())}——这里只写那一条，
 * 并在类注释里写明少的那一档。写一个恒不成立的比较反而是编造。
 *
 * <p>没声明的成员（{@code jumpInFluid}/{@code sinkInFluid}/{@code canDrownInFluidType}/{@code moveInFluid}）
 * 需要流体物理循环与游泳速度属性，这一批不写：缺成员得到 {@code NoSuchMethodError}，比假值诚实。
 */
public interface IForgeLivingEntity extends IForgeEntity {

    /** 上游 {@code default LivingEntity self()}。 */
    @Override
    @SuppressWarnings("unchecked")
    default class_1309 self() {
        return (class_1309) (Object) this;
    }

    /**
     * 这种流体里能不能游泳。
     *
     * <p>上游在这一层多一档「水：看 {@code isSensitiveToWater()}」，那档要 {@code ForgeMod.WATER_TYPE}——
     * 我们还没有 Forge 流体族，那一档取不到，走的就是父接口的 {@code type.canSwim(self())}。
     */
    @Override
    default boolean canSwimInFluidType(FluidType type) {
        return IForgeEntity.super.canSwimInFluidType(type);
    }
}
