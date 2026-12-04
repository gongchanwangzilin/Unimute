package net.minecraftforge.common;

import java.util.Collections;
import java.util.List;
import net.minecraft.class_1761;
import net.minecraft.class_2378;
import net.minecraft.class_2960;
import net.minecraft.class_7923;

/**
 * 创造模式物品栏的排序面（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名类）。
 *
 * <p><b>逐字节对上的两个</b>（{@code javap -p -c} 原文：都只是一次注册表查询）：
 * {@link #getTab(class_2960)} 是 {@code BuiltInRegistries.CREATIVE_MODE_TAB.get(id)}，
 * {@link #getName(class_1761)} 是 {@code BuiltInRegistries.CREATIVE_MODE_TAB.getKey(tab)}。
 * 这两条是模组最常用的（按名字找页、反查页名），照抄。
 *
 * <p><b>与上游的不同（写在明面上）</b>：上游的 {@link #getSortedCreativeModeTabs()} 由数据包里的
 * 排序表（{@code forge:creative_mode_tab_ordering} 那份 JSON）算出一份重排结果，并由一个
 * {@code PreparableReloadListener} 在每次资源重载时重算。我们**还没接那个 reload listener**，
 * 因此这里返回的是**注册表当前顺序**的快照：它是合法的创造页集合，但不是数据包要求的顺序。
 * 后果只落在「页的先后」上（玩家看到的排序可能与 Forge 不同），不会是「少了页」或「打不开页」。
 * 把排序表接进来是登记的债，代码里不假装排过。
 *
 * <p>{@code getReloadListener()} 与 {@code sortTabs()} 里那些私有件没有声明：它们的返回/参数类型
 * （{@code PreparableReloadListener}、{@code BooleanConsumer} 的异步分派）我们这一层给不出实现，
 * 声明一个「注册了但从不重排」的监听器比不声明更糟——它看起来在工作。
 */
public final class CreativeModeTabRegistry {

    public CreativeModeTabRegistry() {}

    /** 创造页的当前顺序（注册表顺序；数据包排序表还没接，见类 javadoc）。 */
    public static List<class_1761> getSortedCreativeModeTabs() {
        return snapshot();
    }

    /** 默认页（上游把「默认」与「排序后」分开存；我们这一版两者同源，见类 javadoc）。 */
    public static List<class_1761> getDefaultTabs() {
        return snapshot();
    }

    /** 按名字取创造页；不存在时 {@code null}（上游 {@code Registry#get} 的原样返回值）。 */
    public static class_1761 getTab(class_2960 name) {
        return class_7923.field_44687.method_10223(name);
    }

    /** 反查创造页的名字；未注册的页给 {@code null}（上游 {@code Registry#getKey} 的原样返回值）。 */
    public static class_2960 getName(class_1761 tab) {
        return class_7923.field_44687.method_10221(tab);
    }

    private static List<class_1761> snapshot() {
        class_2378<class_1761> registry = class_7923.field_44687;
        return Collections.unmodifiableList(List.copyOf(registry.method_10220().toList()));
    }
}
