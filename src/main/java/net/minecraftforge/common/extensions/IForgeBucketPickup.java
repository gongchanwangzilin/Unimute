package net.minecraftforge.common.extensions;

import java.util.Optional;
import net.minecraft.class_2338;
import net.minecraft.class_2680;
import net.minecraft.class_3414;

/**
 * Forge 给 {@code BucketPickup} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeBucketPickup}）。
 *
 * <p><b>为什么这个接口必须存在</b>：注入表把 {@code net.minecraft.class_2263}（{@code BucketPickup}）与这里对上。
 * 原版只有无参的 {@code getPickupSound()}；Forge 要的是<b>按状态</b>的声音——同一个方块在不同状态下（比如
 * 装了水的炼药锅与空的）应该给不同的拾取音。
 *
 * <p><b>依据</b>：上游 sources（{@code forge-1.20.1-47.4.28-sources.jar}，只作阅读依据）；
 * 类名/成员名经 {@code libs/maps} 的 Tiny 表机械翻成 intermediary，并按真实类型编译校验。
 *
 * <p><b>语义照上游</b>：默认忽略状态，转调原版无参那条（{@code BucketPickup#getPickupSound()}）。
 * 需要按状态区分的方块自己覆盖它。
 *
 * <p><b>会抛的成员</b>：无。
 */
public interface IForgeBucketPickup {

    /** 上游 {@code private BucketPickup self()}：{@code (BucketPickup)this}。 */
    @SuppressWarnings("unchecked")
    private net.minecraft.class_2263 self() {
        return (net.minecraft.class_2263) (Object) this;
    }

    /**
     * 按状态给拾取音；默认转调原版无参版本（空 = 这个方块没有拾取音）。
     */
    default Optional<class_3414> getPickupSound(class_2680 state) {
        return self().method_32351();
    }
}
