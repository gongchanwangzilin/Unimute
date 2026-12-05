package net.minecraftforge.common.extensions;

import java.util.Collection;
import net.minecraft.class_3262;

/**
 * Forge 给 {@code PackResources} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgePackResources}）。
 *
 * <p><b>为什么这个接口必须存在</b>：注入表把 {@code net.minecraft.class_3262}（{@code PackResources}）与这里对上。
 * Forge 的资源包选择界面会问两件事：这个包要不要藏起来（内置包）、以及它里面套了哪些包
 * （把多个包合成界面上的一项，同时每个包仍能各自返回资源）。
 *
 * <p><b>依据</b>：上游 sources（{@code forge-1.20.1-47.4.28-sources.jar}，只作阅读依据）；
 * 类名/成员名经 {@code libs/maps} 的 Tiny 表机械翻成 intermediary，并按真实类型编译校验。
 *
 * <p><b>语义照上游</b>：两条默认值都是<b>上游给的语义</b>，不是占位——
 * {@code isHidden()} 默认 {@code false}＝普通包对用户可见；{@code getChildren()} 默认 {@code null}＝这个包没有嵌套子包。
 * 「没有子包」用 {@code null} 表达是上游的约定：返回空集合会让合并逻辑以为「有 0 个孩子」并覆盖掉默认项，
 * **界面里那个包就静默消失了**。「空集合 ≠ 没有」在上游 API 里是常态，写垫片时要逐条看上游用的是哪一个。
 *
 * <p><b>会抛的成员</b>：无。
 */
public interface IForgePackResources {

    /** 这个包要不要从用户界面里藏起来；默认可见。 */
    default boolean isHidden() {
        return false;
    }

    /**
     * 这个包里嵌套的子包；没有就 {@code null}（上游约定，空集合不等于没有）。
     */
    default Collection<class_3262> getChildren() {
        return null;
    }
}
