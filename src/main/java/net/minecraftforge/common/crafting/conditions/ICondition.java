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
 * 配方/数据包条件的公共面（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.common.crafting.conditions.ICondition}，上游源码
 * {@code MCForge-1.20.1/src/main/java/net/minecraftforge/common/crafting/conditions/ICondition.java}）。
 *
 * <p><b>为什么由我们提供</b>：制品里大量条件类实现这个接口（{@code TestCondition}、{@code ModLoadedCondition} …），
 * 而 {@code AddReloadListenerEvent#getConditionContext()} 的返回类型就是 {@link IContext}——
 * 类型不在，模组在链接期就断。
 *
 * <p><b>语义按上游</b>：{@link IContext#getAllTags} 是唯一抽象方法，{@link IContext#getTag} 是它的 default 派生；
 * 两个常量各有明确定义：{@link IContext#EMPTY} 一律空，{@link IContext#TAGS_INVALID} 对标签查询**抛**
 * （上游把它用在「这个上下文不允许用标签条件」的地方——静默给空会让标签条件全判假，配方凭空消失）。
 *
 * <p><b>未实现、因此也不声明</b>：上游的静态便捷入口 {@code shouldRegisterEntry(JsonElement)}
 * （它要 {@code CraftingHelper.processConditions}，我们还没有配方条件求值器）。不声明意味着调用它的模组
 * 在链接期拿到 {@code NoSuchMethodError}，而不是拿到一个编出来的布尔。
 */
public interface ICondition {

    /** 条件自己的标识符（{@code mymod:my_condition}）。 */
    class_2960 getID();

    /** 这个条件在给定上下文下是否成立。 */
    boolean test(IContext context);

    /** 条件求值上下文：这一轮重载里已经拿到的标签。 */
    interface IContext {

        /** 空上下文：任何标签都查不到（上游用于「还没有标签数据」的场合）。 */
        IContext EMPTY = new IContext() {
            @Override
            public <T> Map<class_2960, Collection<class_6880<T>>> getAllTags(class_5321<? extends class_2378<T>> registry) {
                return Collections.emptyMap();
            }
        };

        /**
         * 「这个上下文不允许用标签条件」（上游原样）：查标签直接抛。
         *
         * <p>为什么是抛而不是空：标签条件在空上下文里会**全部判假**，配方就此凭空消失，
         * 而日志里什么都没有——那是本项目明令禁止的静默降级。
         */
        IContext TAGS_INVALID = new IContext() {
            @Override
            public <T> Map<class_2960, Collection<class_6880<T>>> getAllTags(class_5321<? extends class_2378<T>> registry) {
                throw new UnsupportedOperationException(
                        "Usage of tag-based conditions is not permitted in this context!");
            }
        };

        /** 取一个标签的内容；上下文里没有这个标签时给空集合（上游 default 实现）。 */
        default <T> Collection<class_6880<T>> getTag(class_6862<T> key) {
            return getAllTags(key.comp_326()).getOrDefault(key.comp_327(), Set.of());
        }

        /** 这张注册表的全部标签；拿不到标签数据时给空表。 */
        <T> Map<class_2960, Collection<class_6880<T>>> getAllTags(class_5321<? extends class_2378<T>> registry);
    }
}
