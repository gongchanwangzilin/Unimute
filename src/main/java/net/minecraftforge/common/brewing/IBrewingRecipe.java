package net.minecraftforge.common.brewing;

import net.minecraft.class_1799;

/**
 * 自定义酿造配方的接口（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.brewing.IBrewingRecipe}，成员面取自
 * {@code forge-1.20.1-47.4.28-universal.jar} 的 {@code javap -p -s}：三个抽象方法，无常量无默认实现）。
 *
 * <p><b>命名空间</b>：intermediary。{@code ItemStack} = {@code class_1799}。
 *
 * <p><b>三者的语义</b>（酿造台按这个顺序问）：
 * {@code isInput} 判「台上那瓶是不是我能加工的」、{@code isIngredient} 判「上面的材料我认不认」、
 * {@code getOutput} 给结果。返回 {@code class_1799.field_8037}（空栈）表示这一组不成立——上游就是这么
 * 表达「不匹配」的，不是抛异常，也不是返回 {@code null}。
 */
public interface IBrewingRecipe {

    /** 台上那瓶是不是这个配方的输入。 */
    boolean isInput(class_1799 input);

    /**
     * 输入与材料都匹配时给出结果物品，否则给空栈。
     *
     * <p>实现方返回的应当是<b>新栈</b>：调用方会把它直接放进酿造台的结果槽，返回共享实例等于让两个槽位
     * 指向同一份数量。
     */
    class_1799 getOutput(class_1799 input, class_1799 ingredient);

    /** 这个材料是不是这个配方认的。 */
    boolean isIngredient(class_1799 ingredient);
}
