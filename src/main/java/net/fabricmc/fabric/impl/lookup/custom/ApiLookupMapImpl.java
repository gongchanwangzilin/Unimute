package net.fabricmc.fabric.impl.lookup.custom;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import net.fabricmc.fabric.api.lookup.v1.custom.ApiLookupMap;
import net.minecraft.class_2960;

/**
 * 上游 {@code fabric-api-lookup-api-v1 1.6.36+1802ada577}（Minecraft 1.20.1）的
 * {@code net.fabricmc.fabric.impl.lookup.custom.ApiLookupMapImpl}。
 *
 * <p><b>依据</b>：同一个 jar 的 {@code javap -p -s} 与 {@code javap -p -c}：
 * 字段 {@code lookups}（{@code Map<Identifier, StoredLookup<L>>}）与 {@code lookupConstructor}；
 * 公开构造器；{@code synchronized getLookup} 与 {@code synchronized iterator}；嵌套 {@code StoredLookup}。
 *
 * <h2>逐成员（上游字节码原样）</h2>
 *
 * <ul>
 *   <li>{@code getLookup}——三条 {@code requireNonNull}（{@code "Lookup Identifier may not be null."} /
 *       {@code "API class may not be null."} / {@code "Context class may not be null."}）→
 *       按标识符 {@code computeIfAbsent} 建一次 → <b>类对必须逐字相同</b>：同一个标识符换了 apiClass 或
 *       contextClass 就抛 {@code IllegalStateException}（消息文本照抄），<b>不是</b>悄悄再建一个。
 *       这条判据挡的是「两个模组撞了同一个通道名、API 类型却不同」——放过去会让一方永远查不到。</li>
 *   <li>{@code iterator}——按已建顺序遍历查找对象（上游用 {@code StoredLookup::lookup} 映射）。</li>
 * </ul>
 */
public final class ApiLookupMapImpl<L> implements ApiLookupMap<L> {

    private final Map<class_2960, StoredLookup<L>> lookups = new HashMap<>();
    private final LookupConstructor<L> lookupConstructor;

    public ApiLookupMapImpl(LookupConstructor<L> lookupConstructor) {
        this.lookupConstructor = Objects.requireNonNull(lookupConstructor, "lookupConstructor");
    }

    @Override
    public synchronized L getLookup(class_2960 id, Class<?> apiClass, Class<?> contextClass) {
        Objects.requireNonNull(id, "Lookup Identifier may not be null.");
        Objects.requireNonNull(apiClass, "API class may not be null.");
        Objects.requireNonNull(contextClass, "Context class may not be null.");

        StoredLookup<L> stored = lookups.computeIfAbsent(id,
                key -> new StoredLookup<>(lookupConstructor.get(key, apiClass, contextClass), apiClass,
                        contextClass));
        if (stored.apiClass == apiClass && stored.contextClass == contextClass) {
            return stored.lookup;
        }
        throw new IllegalStateException(String.format(
                "Lookup with id %s is already registered with api class %s and context class %s. "
                        + "It can't be registered with api class %s and context class %s.",
                id,
                stored.apiClass.getCanonicalName(),
                stored.contextClass.getCanonicalName(),
                apiClass.getCanonicalName(),
                contextClass.getCanonicalName()));
    }

    @Override
    public synchronized Iterator<L> iterator() {
        return lookups.values().stream().map(stored -> stored.lookup).iterator();
    }

    /** 一个标识符下登记的那个查找对象，连同它建档时的类对（类对用于撞名判据）。 */
    private static final class StoredLookup<L> {

        private final L lookup;
        private final Class<?> apiClass;
        private final Class<?> contextClass;

        private StoredLookup(L lookup, Class<?> apiClass, Class<?> contextClass) {
            this.lookup = lookup;
            this.apiClass = apiClass;
            this.contextClass = contextClass;
        }
    }
}
