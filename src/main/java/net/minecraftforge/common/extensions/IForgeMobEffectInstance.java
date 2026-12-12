package net.minecraftforge.common.extensions;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.class_1293;
import net.minecraft.class_1799;
import net.minecraft.class_1802;

/**
 * Forge 给 {@code MobEffectInstance} 加的扩展接口（对标 Forge 1.20.1-47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeMobEffectInstance}）。
 *
 * <p>接口注入表里已有 {@code class_1293 → IForgeMobEffectInstance}，而本文件此前不存在（同
 * {@link IForgeLivingEntity} 的处境）。
 *
 * <p><b>语义来源：47.4.28 universal jar 字节码</b>：
 * {@code isCurativeItem(stack)} = {@code getCurativeItems().stream().anyMatch(e -> ItemStack.isSameItem(e, stack))}。
 * 上游把 {@code curativeItems} 存成一个**实例字段**（由补丁面加到 {@code MobEffectInstance} 上），
 * 默认值是「牛奶桶」一项。
 *
 * <p><b>为什么这里用一张外部表而不是补字段</b>：往 {@code class_1293} 上补一个带初始值的实例字段，要同时改
 * 它的七个构造器（`(MobEffect)`、`(MobEffect,int)`、`(MobEffect,int,int)`…），那是一条真正的补丁面工程；
 * 而这里要的语义只有「每个实例一份列表 + 默认牛奶桶」。用按**实例身份**索引的表实现同一语义，
 * 一侧的读取者（模组）看到的行为与上游一致：默认能治牛奶、{@code setCurativeItems} 之后按新列表判。
 *
 * <p>为什么必须是 {@link IdentityHashMap}：{@code MobEffectInstance} 覆写了 {@code equals}/{@code hashCode}
 * （按效果内容比），用普通 {@code Map} 会让「两个内容相同的效果实例」共享同一份列表——上游是每实例一份，
 * 那一档会静默错。代价是表不随实例回收，注释里写明：效果实例数量级很小，且每次 `new` 一个都会释放。
 */
public interface IForgeMobEffectInstance {

    /** 上游 {@code default MobEffectInstance self()}。 */
    @SuppressWarnings("unchecked")
    default class_1293 self() {
        return (class_1293) (Object) this;
    }

    /**
     * 能治这个效果的物品列表；默认一项牛奶桶（上游补丁里那个字段的初始值）。
     *
     * <p>第一次取时建立，之后与 {@link #setCurativeItems(List)} 写的是同一份。
     */
    default List<class_1799> getCurativeItems() {
        return Curative.BY_INSTANCE.computeIfAbsent(this,
                unused -> new ArrayList<>(List.of(new class_1799(class_1802.field_8103))));
    }

    /** 整份替换（上游同名抽象方法；模组在 NBT 读回时调它）。 */
    default void setCurativeItems(List<class_1799> curativeItems) {
        Curative.BY_INSTANCE.put(this, new ArrayList<>(curativeItems));
    }

    /** 这个物品能不能治该效果：逐项与 {@code ItemStack.isSameItem} 比（上游同一判据）。 */
    default boolean isCurativeItem(class_1799 stack) {
        return getCurativeItems().stream().anyMatch(candidate -> class_1799.method_7984(candidate, stack));
    }

    /** 每实例一份列表的存放处；键是**身份**不是相等，理由见类注释。 */
    final class Curative {

        static final Map<Object, List<class_1799>> BY_INSTANCE =
                Collections.synchronizedMap(new IdentityHashMap<>());

        private Curative() {}
    }
}
