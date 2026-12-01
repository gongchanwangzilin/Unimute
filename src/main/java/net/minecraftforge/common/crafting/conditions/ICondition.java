package net.minecraftforge.common.crafting.conditions;

import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import net.minecraft.class_2378;
import net.minecraft.class_2960;
import net.minecraft.class_5321;
import net.minecraft.class_6862;
import net.minecraft.class_6880;

/**
 * 配方/数据包条目的「加载条件」（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名接口与嵌套
 * {@link IContext}，成员与两个内建上下文按 {@code javap -p -c} 对齐）。
 *
 * <p><b>已实现</b>：{@link #getID()}、{@link #test(IContext)}、{@link IContext#getTag}、
 * {@code IContext.EMPTY}（{@code getAllTags} 返回空表）、{@code IContext.TAGS_INVALID}
 * （{@code getAllTags} 抛 {@code UnsupportedOperationException("Usage of tag-based conditions is not permitted in this context!")}
 * ——上游在同一处用这句原文拒绝，照抄）。
 *
 * <p><b>「这个条目该不该注册」的判据只有一处</b>：
 * {@code CraftingHelper.processConditions(JsonObject, key, IContext)} 与它调用的数组重载（{@code ee001cc2e} 之后的
 * {@code CraftingHelper} 一批）。本接口**不声明** {@code shouldRegisterEntry}——上游 1.20.1 的 {@code ICondition}
 * 也没有这个成员（{@code javap -p} 只有 {@code getID} 与 {@code test}），凭空加一个等于给模组一个我们自造的入口。
 * 两处各写一份条件求值必然漂移，而漂移的后果是「数据包被跳过」这种静默少算。
 */
public interface ICondition {

    /** 这条条件的 id（{@code namespace:path}），也是 JSON 里 {@code "type"} 字段的取值。 */
    class_2960 getID();

    /** 条件在这一次加载里成不成立。 */
    boolean test(IContext context);

    /**
     * 条件求值需要用到的标签视图（上游嵌套接口）。
     *
     * <p>{@link #getTag} 的默认实现是「按注册表取全部标签、再按键名取条目、取不到给空集合」——
     * 三个动作都照抄，取不到时给 {@link Set#of()} 而不是 {@code null}。
     */
    interface IContext {

        /** 没有任何标签的上下文：{@code getAllTags} 恒空表（上游匿名类 {@code IContext$1}）。 */
        IContext EMPTY = new IContext() {
            @Override
            public <T> Map<class_2960, Collection<class_6880<T>>> getAllTags(
                    class_5321<? extends class_2378<T>> registry) {
                return Collections.emptyMap();
            }
        };

        /** 禁止用标签的条件求值场合（配方早期解析等）：一读标签就抛，消息用上游原文。 */
        IContext TAGS_INVALID = new IContext() {
            @Override
            public <T> Map<class_2960, Collection<class_6880<T>>> getAllTags(
                    class_5321<? extends class_2378<T>> registry) {
                throw new UnsupportedOperationException(
                        "Usage of tag-based conditions is not permitted in this context!");
            }
        };

        default <T> Collection<class_6880<T>> getTag(class_6862<T> tagKey) {
            return getAllTags(tagKey.comp_326()).getOrDefault(tagKey.comp_327(), Set.of());
        }

        <T> Map<class_2960, Collection<class_6880<T>>> getAllTags(
                class_5321<? extends class_2378<T>> registry);
    }
}
