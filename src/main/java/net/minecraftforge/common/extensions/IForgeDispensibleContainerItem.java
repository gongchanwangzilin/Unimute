package net.minecraftforge.common.extensions;

import net.minecraft.class_1657;
import net.minecraft.class_1799;
import net.minecraft.class_1937;
import net.minecraft.class_2338;
import net.minecraft.class_3965;
import net.minecraft.class_5633;

/**
 * Forge 给 {@code DispensibleContainerItem} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeDispensibleContainerItem}）。
 *
 * <p><b>为什么这个接口必须存在</b>：注入表把 {@code net.minecraft.class_5633}
 * （{@code DispensibleContainerItem}）与这里对上。原版的 {@code method_7731} 只收四个参数；
 * Forge 多给一个「用的哪个物品栈」——同一个方块被不同的桶倒空时（水桶与炼药锅），
 * 模组要能区分手里的容器，所以这一格必须补进来。
 *
 * <p><b>依据</b>：上游 sources（{@code forge-1.20.1-47.4.28-sources.jar}，只作阅读依据）；类名/成员名经
 * {@code libs/maps} 的 Tiny 表机械翻成 intermediary，并按真实类型编译校验。
 *
 * <p><b>语义照上游</b>：丢掉容器那一格，转调原版 {@code method_7731}（{@code emptyContents}）——
 * 上游原文就是 {@code self().m_142073_(player, level, pos, hitResult)}，多出来的 {@code container}
 * 在默认实现里不参与判断，只给覆盖者用。
 *
 * <p><b>会抛的成员</b>：无。
 */
public interface IForgeDispensibleContainerItem {

    /** 上游 {@code private DispensibleContainerItem self()}。 */
    @SuppressWarnings("unchecked")
    private class_5633 self() {
        return (class_5633) (Object) this;
    }

    /**
     * 把容器里的东西倒进世界，返回是否倒成功。
     *
     * <p>上游把 {@code player}／{@code hitResult}／{@code container} 都标成可空（发射器这类方块没有玩家、
     * 也没有交互命中），所以形参不加基本类型以外的约束，转调原版那条即可。
     */
    default boolean emptyContents(class_1657 player, class_1937 level, class_2338 pos,
            class_3965 hitResult, class_1799 container) {
        return self().method_7731(player, level, pos, hitResult);
    }
}
