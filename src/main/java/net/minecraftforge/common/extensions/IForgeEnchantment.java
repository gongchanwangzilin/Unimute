package net.minecraftforge.common.extensions;

import java.util.Set;
import net.minecraft.class_1310;
import net.minecraft.class_1792;
import net.minecraft.class_1799;
import net.minecraft.class_1886;
import net.minecraft.class_1887;

/**
 * Forge 给 {@code Enchantment} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeEnchantment}）。
 *
 * <p><b>为什么这个接口必须存在</b>：注入表把 {@code net.minecraft.class_1887}（{@code Enchantment}）与这里对上。
 * 原版的 {@code getDamageBonus(int, MobType)} 不知道打的是哪个物品栈，Forge 补一个带物品栈的版本，
 * 好让「对亡灵额外伤害」这类附魔能按武器材质分档；创造栏还要问「这本附魔书能不能放进这个栏位」。
 *
 * <p><b>依据</b>：上游 sources（{@code forge-1.20.1-47.4.28-sources.jar}，只作阅读依据）；类名/成员名经
 * {@code libs/maps} 的 Tiny 表机械翻成 intermediary，并按真实类型编译校验。
 *
 * <p><b>会抛的成员</b>：{@link #allowedInCreativeTab}，理由见该方法的注释。
 */
public interface IForgeEnchantment {

    /** 上游 {@code private Enchantment self()}。 */
    @SuppressWarnings("unchecked")
    private class_1887 self() {
        return (class_1887) (Object) this;
    }

    /**
     * 带物品栈的伤害加成：上游丢掉物品栈那一格，转调原版 {@code method_8196}（{@code getDamageBonus}）。
     *
     * <p>默认实现故意不看 {@code enchantedItem}——上游原文如此；按材质分档的附魔自己覆盖它。
     */
    default float getDamageBonus(int level, class_1310 mobType, class_1799 enchantedItem) {
        return self().method_8196(level, mobType);
    }

    /**
     * 这本附魔书能不能放进「允许这些分类」的创造栏。
     *
     * <p><b>为什么带码抛</b>：上游是两个条件相与——
     * {@code self().isAllowedOnBooks() && allowedCategories.contains(self().f_44672_)}。
     * 后一半我们有（{@code f_44672_} = {@code class_1887.field_9083}，即 {@code category} 字段），
     * <b>但前一半 {@code isAllowedOnBooks()} 在 vanilla 的 {@code Enchantment} 里不存在</b>
     * （mojmap jar 实测 0 处，Forge 补丁 jar 才有），我们读不到。
     *
     * <p>只做后一半等于<b>把「这本书不允许附魔」的情况静默放行</b>：创造栏里会多出一本本不该出现的书，
     * 而日志里没有任何一行。所以这里必须响亮——不返回 {@code false}，也不返回 {@code true}。
     */
    default boolean allowedInCreativeTab(class_1792 book, Set<class_1886> allowedCategories) {
        throw new UnsupportedOperationException(
                "ENCHANTMENT_ALLOWED_IN_TAB_UNIMPLEMENTED: IForgeEnchantment#allowedInCreativeTab —— 上游 = "
                        + "isAllowedOnBooks() && allowedCategories.contains(category)；isAllowedOnBooks 是 Forge 对原版 "
                        + "Enchantment 的补丁新增（vanilla 该类里没有），本宿主不改原版字节，读不到这一半判据");
    }
}
