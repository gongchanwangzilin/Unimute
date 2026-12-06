package net.minecraftforge.common.extensions;

import com.google.gson.JsonObject;
import net.minecraft.class_1860;
import net.minecraft.class_1865;
import net.minecraft.class_2960;
import net.minecraftforge.common.crafting.conditions.ICondition;

/**
 * Forge 给 {@code RecipeSerializer} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeRecipeSerializer}）。
 *
 * <p><b>为什么这个接口必须存在</b>：注入表把 {@code net.minecraft.class_1865}（{@code RecipeSerializer}）与这里对上。
 * Forge 的配方反序列化在解析 JSON 时会顺带求值**条件**（{@code ICondition}），所以它需要一份能带着条件上下文
 * 反序列化的入口：{@code fromJson(location, json, context)}。模组写的自定义序列化器按这个签名覆盖。
 *
 * <p><b>依据</b>：上游 sources（{@code forge-1.20.1-47.4.28-sources.jar}，只作阅读依据）；
 * 类名/成员名经 {@code libs/maps} 的 Tiny 表机械翻成 intermediary，并按真实类型编译校验。
 *
 * <p><b>语义照上游</b>：这一层只做转交——默认实现忽略条件上下文，直接调原版的
 * {@code fromJson(ResourceLocation, JsonObject)}。**条件本身不在这里求值**：需要条件的序列化器自己覆盖它并读
 * {@code context}（上游就是这么设计的，默认实现没有条件可读）。所以这里不返回 {@code null}、也不编造空配方。
 *
 * <p><b>会抛的成员</b>：无（上游只有这一条 default，且是直接转交）。
 */
public interface IForgeRecipeSerializer<T extends class_1860<?>> {

    /** 上游 {@code private RecipeSerializer<T> self()}：把 {@code this} 收回具体类型。 */
    @SuppressWarnings("unchecked")
    private class_1865<T> self() {
        return (class_1865<T>) (Object) this;
    }

    /**
     * 带条件上下文的反序列化；默认忽略上下文，转调原版那条。
     */
    default T fromJson(class_2960 recipeLoc, JsonObject recipeJson, ICondition.IContext context) {
        return self().method_8121(recipeLoc, recipeJson);
    }
}
