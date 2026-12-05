package net.minecraftforge.common.extensions;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.class_1291;
import net.minecraft.class_1293;
import net.minecraft.class_1799;
import net.minecraft.class_1802;

/**
 * Forge 给 {@code MobEffect} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeMobEffect}）。
 *
 * <p><b>为什么这个接口必须存在</b>：注入表把 {@code net.minecraft.class_1291}（{@code MobEffect}）与这里对上。
 * 原版把「能不能被治愈、治愈用哪个物品」写死在 {@code MobEffectInstance} 里；Forge 让效果自己回答，
 * 于是模组可以定义自己的解药，而不用改原版那一张表。第二个成员是排序键——状态栏里同一排效果按它排。
 *
 * <p><b>依据</b>：上游 sources（{@code forge-1.20.1-47.4.28-sources.jar}，只作阅读依据）；类名/成员名经
 * {@code libs/maps} 的 Tiny 表机械翻成 intermediary，并按真实类型编译校验。
 *
 * <p><b>语义照上游</b>：{@link #getCurativeItems()} 每次都新建一份列表（不共享可变表——调用方会往里加/删，
 * 共享一份会让两个效果互相污染）；{@link #getSortOrder} 默认取效果自身颜色。
 *
 * <p><b>会抛的成员</b>：无。
 */
public interface IForgeMobEffect {

    /** 上游 {@code private MobEffect self()}。 */
    @SuppressWarnings("unchecked")
    private class_1291 self() {
        return (class_1291) (Object) this;
    }

    /**
     * 能解掉这个效果的新物品列表。
     *
     * <p>上游默认只放一件：{@code Items.f_42455_}（intermediary {@code class_1802.field_8103}，即原版那件通用解药）。
     * 「新的、可改的」是关键——宿主要把这个表交给每一个新建的 {@code MobEffectInstance}，
     * 返回共享表的话，第一个模组往里加一件解药，后面所有效果都会跟着多一件。
     */
    default List<class_1799> getCurativeItems() {
        ArrayList<class_1799> ret = new ArrayList<class_1799>();
        ret.add(new class_1799(class_1802.field_8103));
        return ret;
    }

    /**
     * 状态栏里的排序键；默认取效果自身的颜色（上游 {@code self().m_19484_} = {@code getColor()}）。
     */
    default int getSortOrder(class_1293 effectInstance) {
        return self().method_5556();
    }
}
