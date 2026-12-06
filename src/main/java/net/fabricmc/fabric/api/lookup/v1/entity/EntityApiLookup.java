package net.fabricmc.fabric.api.lookup.v1.entity;

import java.util.function.BiFunction;
import net.fabricmc.fabric.impl.lookup.entity.EntityApiLookupImpl;
import net.minecraft.class_1297;
import net.minecraft.class_1299;
import net.minecraft.class_2960;

/**
 * 上游 {@code fabric-api-lookup-api-v1 1.6.36+1802ada577}（Minecraft 1.20.1）的 {@code EntityApiLookup}。
 *
 * <p><b>依据</b>：{@code fabric-api-lookup-api-v1-1.6.36+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}（含 {@code impl/lookup/entity/EntityApiLookupImpl} 的方法体与
 * {@code checkSelfImplementingTypes} 的 lambda 字节码）。
 *
 * <h2>对齐情况：10 个成员全部实现，无抛</h2>
 *
 * <ul>
 *   <li>{@code get}——按「标识符 + apiClass + contextClass」三元组去重。</li>
 *   <li>{@code find(entity, context)}——见实现类：先过原版「实体是否有效」判据
 *       （{@code class_1301.field_6154}），再按 {@code entity.getType()} 取提供者，取不到按登记顺序问兜底。</li>
 *   <li>{@code registerForTypes} / {@code registerFallback} / {@code getProvider} / 三个标识成员——见实现类。</li>
 *   <li>{@code registerSelf(EntityType...)}——上游把类型记进 {@code REGISTERED_SELVES}（按 apiClass 分组），
 *       并登记「实体自己就是 API 类型」的提供者；服务端启动时由
 *       {@code EntityApiLookupImpl.checkSelfImplementingTypes(server)} 逐个造实体验证，
 *       造不出来抛 {@code NullPointerException}、类对不上抛 {@code IllegalArgumentException}（消息文本照抄）。</li>
 *   <li>{@code registerForType}（默认方法）——上游把 {@code BiFunction} 包成 {@code EntityApiProvider} 后转发。</li>
 * </ul>
 */
public interface EntityApiLookup<A, C> {

    /** 按三元组取（或建）一个查找对象。 */
    static <A, C> EntityApiLookup<A, C> get(class_2960 id, Class<A> apiClass, Class<C> contextClass) {
        return EntityApiLookupImpl.get(id, apiClass, contextClass);
    }

    /** 这个实体能提供什么 API。 */
    A find(class_1297 entity, C context);

    /** 让这些实体类型「自己就是 API 类型」（实体类实现 {@code apiClass}）。 */
    void registerSelf(class_1299<?>... entityTypes);

    /** 给这个实体类型登记提供者（上游默认方法：包成 {@code EntityApiProvider} 再转发）。 */
    @SuppressWarnings("unchecked")
    default <T extends class_1297> void registerForType(BiFunction<T, C, A> provider, class_1299<T> entityType) {
        registerForTypes((entity, context) -> provider.apply((T) entity, context), entityType);
    }

    /** 给这些实体类型登记同一个提供者。 */
    void registerForTypes(EntityApiProvider<A, C> provider, class_1299<?>... entityTypes);

    /** 登记兜底提供者。 */
    void registerFallback(EntityApiProvider<A, C> fallbackProvider);

    /** 本查找对象的标识符。 */
    class_2960 getId();

    /** API 类型。 */
    Class<A> apiClass();

    /** 上下文类型。 */
    Class<C> contextClass();

    /** 这个实体类型登记的提供者（不含兜底）。 */
    EntityApiProvider<A, C> getProvider(class_1299<?> entityType);

    /** 按「实体 + 上下文」产出 API 实例。 */
    interface EntityApiProvider<A, C> {

        A find(class_1297 entity, C context);
    }
}
