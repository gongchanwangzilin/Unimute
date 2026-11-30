package net.minecraftforge.common.capabilities;

import net.minecraft.class_2350;
import net.minecraftforge.common.util.LazyOptional;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.capabilities.ICapabilityProvider}。
 *
 * <p>物品、方块实体、实体都靠它「被问一句：你有没有这个能力」。上游两个成员：
 * <ul>
 *   <li>抽象 {@code getCapability(Capability<T>, Direction)} —— 带方向的那一次，是真正的查询；</li>
 *   <li>默认 {@code getCapability(Capability<T>)} —— 就是把方向传 {@code null}。</li>
 * </ul>
 *
 * <p>方向形参用 intermediary 名 {@code class_2350}（{@code net.minecraft.core.Direction}）：模组的字节码里
 * 就是这个名字，声明成官方拼写反而对不上。
 */
public interface ICapabilityProvider {

    /** 查这个提供者身上的能力；{@code facing} 为 {@code null} 表示「不分面」。 */
    <T> LazyOptional<T> getCapability(Capability<T> capability, class_2350 facing);

    /** 不分面查询（上游默认实现：把 {@code null} 交给带方向的那一次）。 */
    default <T> LazyOptional<T> getCapability(Capability<T> capability) {
        return getCapability(capability, null);
    }
}
