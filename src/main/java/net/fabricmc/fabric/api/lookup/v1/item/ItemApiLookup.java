package net.fabricmc.fabric.api.lookup.v1.item;

import net.fabricmc.fabric.impl.lookup.item.ItemApiLookupImpl;
import net.minecraft.class_1792;
import net.minecraft.class_1799;
import net.minecraft.class_1935;
import net.minecraft.class_2960;

/**
 * 上游 {@code fabric-api-lookup-api-v1 1.6.36+1802ada577}（Minecraft 1.20.1）的 {@code ItemApiLookup}。
 *
 * <p><b>依据</b>：{@code fabric-api-lookup-api-v1-1.6.36+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}（含 {@code impl/lookup/item/ItemApiLookupImpl} 的方法体）。
 *
 * <h2>对齐情况：9 个成员全部实现，无抛</h2>
 *
 * <ul>
 *   <li>{@code get}——按「标识符 + apiClass + contextClass」三元组去重（复用 {@code ApiLookupMap}）。</li>
 *   <li>{@code find(ItemStack, context)}——上游字节码：{@code requireNonNull(stack, "ItemStack may not be null.")}
 *       → 按 {@code stack.getItem()} 取提供者 → 取到且结果非 null 就返回 → 否则按登记顺序问兜底。</li>
 *   <li>{@code registerForItems}——空数组抛 {@code IllegalArgumentException}
 *       （{@code "Must register at least one ItemConvertible instance with an ItemApiProvider."}），
 *       {@code ItemConvertible} 转成 {@code Item} 后为 null 抛 NPE（{@code "Item convertible in item form may not be null."}）。</li>
 *   <li>{@code registerSelf}——上游要求<b>物品实例本身就是 API 类型</b>：{@code apiClass.isAssignableFrom(item.getClass())}，
 *       不满足时打一行警告（{@code "Failed to register self-implementing items. API class %s is not assignable from item class %s."}），
 *       满足时把它登记成「返回物品自己」的提供者。</li>
 *   <li>{@code registerFallback} / {@code getProvider} / {@code getId} / {@code apiClass} / {@code contextClass}——见实现类。</li>
 * </ul>
 */
public interface ItemApiLookup<A, C> {

    /** 按三元组取（或建）一个查找对象。 */
    static <A, C> ItemApiLookup<A, C> get(class_2960 id, Class<A> apiClass, Class<C> contextClass) {
        return ItemApiLookupImpl.get(id, apiClass, contextClass);
    }

    /** 这个物品栈能提供什么 API。 */
    A find(class_1799 stack, C context);

    /** 让这些物品「自己就是 API 类型」（物品类实现 {@code apiClass}）。 */
    void registerSelf(class_1935... itemConvertibles);

    /** 给这些物品登记同一个提供者。 */
    void registerForItems(ItemApiProvider<A, C> provider, class_1935... itemConvertibles);

    /** 登记兜底提供者。 */
    void registerFallback(ItemApiProvider<A, C> fallbackProvider);

    /** 本查找对象的标识符。 */
    class_2960 getId();

    /** API 类型。 */
    Class<A> apiClass();

    /** 上下文类型。 */
    Class<C> contextClass();

    /** 这个物品登记的提供者（不含兜底）。 */
    ItemApiProvider<A, C> getProvider(class_1792 item);

    /** 按「物品栈 + 上下文」产出 API 实例。 */
    interface ItemApiProvider<A, C> {

        A find(class_1799 stack, C context);
    }
}
