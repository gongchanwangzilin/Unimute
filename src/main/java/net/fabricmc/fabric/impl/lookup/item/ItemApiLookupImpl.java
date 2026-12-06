package net.fabricmc.fabric.impl.lookup.item;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import net.fabricmc.fabric.api.lookup.v1.custom.ApiLookupMap;
import net.fabricmc.fabric.api.lookup.v1.custom.ApiProviderMap;
import net.fabricmc.fabric.api.lookup.v1.item.ItemApiLookup;
import net.minecraft.class_1792;
import net.minecraft.class_1799;
import net.minecraft.class_1935;
import net.minecraft.class_2960;

/**
 * 上游 {@code fabric-api-lookup-api-v1 1.6.36+1802ada577}（Minecraft 1.20.1）的
 * {@code net.fabricmc.fabric.impl.lookup.item.ItemApiLookupImpl}。
 *
 * <p><b>依据</b>：同一个 jar 的 {@code javap -p -s} 与 {@code javap -p -c}：全局 {@code LOOKUPS}
 * （{@code ApiLookupMap}）、{@code identifier}/{@code apiClass}/{@code contextClass}、
 * {@code providerMap}（{@code ApiProviderMap<Item, ItemApiProvider>}）、{@code fallbackProviders}。
 *
 * <h2>逐成员（上游字节码原样）</h2>
 *
 * <ul>
 *   <li>{@code find}——{@code requireNonNull(stack, "ItemStack may not be null.")} →
 *       {@code providerMap.get(stack.getItem())} → 命中且结果非 null 直接返回 → 否则按登记顺序问兜底，
 *       第一个非 null 结果胜出。</li>
 *   <li>{@code registerForItems}——{@code requireNonNull(provider, "ItemApiProvider may not be null.")}；
 *       空数组抛 {@code IllegalArgumentException("Must register at least one ItemConvertible instance with an ItemApiProvider.")}；
 *       每个 {@code ItemConvertible#asItem()} 为 null 抛 NPE
 *       （{@code "Item convertible in item form may not be null."}）；已登记过的物品保留先登记者并打一行警告。</li>
 *   <li>{@code registerSelf}——{@code apiClass.isAssignableFrom(item.getClass())} 不成立时打警告并跳过该项
 *       （消息文本照抄上游），成立时登记「返回该物品本身」的提供者。</li>
 *   <li>{@code registerFallback}——追加到兜底列表。</li>
 * </ul>
 */
public final class ItemApiLookupImpl<A, C> implements ItemApiLookup<A, C> {

    private static final ApiLookupMap<ItemApiLookup<?, ?>> LOOKUPS =
            ApiLookupMap.create(ItemApiLookupImpl::new);

    private static final java.util.logging.Logger LOGGER =
            java.util.logging.Logger.getLogger("unimute.fabric.lookup");

    private final class_2960 identifier;
    private final Class<A> apiClass;
    private final Class<C> contextClass;
    private final ApiProviderMap<class_1792, ItemApiProvider<A, C>> providerMap = ApiProviderMap.create();
    private final List<ItemApiProvider<A, C>> fallbackProviders = new CopyOnWriteArrayList<>();

    private ItemApiLookupImpl(class_2960 id, Class<?> apiClass, Class<?> contextClass) {
        this.identifier = id;
        @SuppressWarnings("unchecked")
        Class<A> api = (Class<A>) apiClass;
        this.apiClass = api;
        @SuppressWarnings("unchecked")
        Class<C> context = (Class<C>) contextClass;
        this.contextClass = context;
    }

    /** 按三元组取（或建）一个查找对象。 */
    @SuppressWarnings("unchecked")
    public static <A, C> ItemApiLookup<A, C> get(class_2960 id, Class<A> apiClass, Class<C> contextClass) {
        return (ItemApiLookup<A, C>) LOOKUPS.getLookup(id, apiClass, contextClass);
    }

    @Override
    public A find(class_1799 stack, C context) {
        Objects.requireNonNull(stack, "ItemStack may not be null.");
        ItemApiProvider<A, C> provider = providerMap.get(stack.method_7909());
        if (provider != null) {
            A result = provider.find(stack, context);
            if (result != null) {
                return result;
            }
        }
        for (ItemApiProvider<A, C> fallback : fallbackProviders) {
            A result = fallback.find(stack, context);
            if (result != null) {
                return result;
            }
        }
        return null;
    }

    @Override
    public void registerSelf(class_1935... itemConvertibles) {
        Objects.requireNonNull(itemConvertibles, "itemConvertibles");
        for (class_1935 convertible : itemConvertibles) {
            class_1792 item = convertible.method_8389();
            Objects.requireNonNull(item, "Item convertible in item form may not be null.");
            if (!apiClass.isAssignableFrom(item.getClass())) {
                LOGGER.warning(String.format(
                        "Failed to register self-implementing items. API class %s is not assignable from item class %s.",
                        apiClass.getCanonicalName(), item.getClass().getCanonicalName()));
                continue;
            }
            registerForItems((stack, context) -> {
                class_1792 self = stack.method_7909();
                if (apiClass.isInstance(self)) {
                    return apiClass.cast(self);
                }
                return null;
            }, convertible);
        }
    }

    @Override
    public void registerForItems(ItemApiProvider<A, C> provider, class_1935... itemConvertibles) {
        Objects.requireNonNull(provider, "ItemApiProvider may not be null.");
        if (itemConvertibles.length == 0) {
            throw new IllegalArgumentException(
                    "Must register at least one ItemConvertible instance with an ItemApiProvider.");
        }
        for (class_1935 convertible : itemConvertibles) {
            class_1792 item = convertible.method_8389();
            Objects.requireNonNull(item, "Item convertible in item form may not be null.");
            ItemApiProvider<A, C> existing = providerMap.putIfAbsent(item, provider);
            if (existing != null) {
                LOGGER.warning("Item " + item + " already has a provider registered for lookup " + identifier
                        + "; keeping the first one and ignoring the new registration.");
            }
        }
    }

    @Override
    public void registerFallback(ItemApiProvider<A, C> fallbackProvider) {
        Objects.requireNonNull(fallbackProvider, "ItemApiProvider may not be null.");
        fallbackProviders.add(fallbackProvider);
    }

    @Override
    public class_2960 getId() {
        return identifier;
    }

    @Override
    public Class<A> apiClass() {
        return apiClass;
    }

    @Override
    public Class<C> contextClass() {
        return contextClass;
    }

    @Override
    public ItemApiProvider<A, C> getProvider(class_1792 item) {
        return providerMap.get(item);
    }
}
