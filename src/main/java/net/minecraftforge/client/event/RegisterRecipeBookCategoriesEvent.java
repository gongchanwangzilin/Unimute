package net.minecraftforge.client.event;

import com.google.common.collect.ImmutableList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.class_1860;
import net.minecraft.class_314;
import net.minecraft.class_3956;
import net.minecraft.class_5421;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.RegisterRecipeBookCategoriesEvent}
 *
 * <p>给原版配方书登记自定义分类，让模组的界面也能用配方书。在模组事件总线上派发，
 * 不可取消、无结果。原版类型名按运行期 intermediary 写法：
 * {@code RecipeBookCategories} = {@code class_314}、{@code RecipeBookType} = {@code class_5421}、
 * {@code RecipeType} = {@code class_3956}、{@code Recipe} = {@code class_1860}。
 *
 * <p><b>已实现</b>（成员名、描述符、构造器可见性逐条对齐上游 47.4.28）：
 * {@code RegisterRecipeBookCategoriesEvent}（{@code registerAggregateCategory}/
 * {@code registerBookCategories}/{@code registerRecipeCategoryFinder}）。
 *
 * <p><b>未实现</b>：派发本身（派发点在宿主的模组事件总线装配里）。上游 47.4.28 没有别的成员。
 *
 * <p>三个 {@code Map} 都是派发方持有的活引用：写入即生效，拷贝会让登记静默丢失。
 * 列表用 {@code ImmutableList.copyOf} 是上游原样——分类列表在派发之后不应再被改。
 */
public class RegisterRecipeBookCategoriesEvent extends Event implements IModBusEvent {

    private final Map<class_314, ImmutableList<class_314>> aggregateCategories;

    private final Map<class_5421, ImmutableList<class_314>> typeCategories;

    private final Map<class_3956<?>, Function<class_1860<?>, class_314>> recipeCategoryLookups;

    public RegisterRecipeBookCategoriesEvent(Map<class_314, ImmutableList<class_314>> aggregateCategories,
            Map<class_5421, ImmutableList<class_314>> typeCategories,
            Map<class_3956<?>, Function<class_1860<?>, class_314>> recipeCategoryLookups) {
        this.aggregateCategories = aggregateCategories;
        this.typeCategories = typeCategories;
        this.recipeCategoryLookups = recipeCategoryLookups;
    }

    /** 登记某个聚合分类由哪几个分类组成。 */
    public void registerAggregateCategory(class_314 category, List<class_314> others) {
        aggregateCategories.put(category, ImmutableList.copyOf(others));
    }

    /** 登记某个配方书类型由哪几个分类组成。 */
    public void registerBookCategories(class_5421 type, List<class_314> categories) {
        typeCategories.put(type, ImmutableList.copyOf(categories));
    }

    /** 给某个配方类型登记「这条配方属于哪个分类」的判据。 */
    public void registerRecipeCategoryFinder(class_3956<?> type,
            Function<class_1860<?>, class_314> lookup) {
        recipeCategoryLookups.put(type, lookup);
    }
}
