package net.fabricmc.fabric.impl.lookup.entity;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import net.fabricmc.fabric.api.lookup.v1.custom.ApiLookupMap;
import net.fabricmc.fabric.api.lookup.v1.custom.ApiProviderMap;
import net.fabricmc.fabric.api.lookup.v1.entity.EntityApiLookup;
import net.minecraft.class_1297;
import net.minecraft.class_1299;
import net.minecraft.class_1301;
import net.minecraft.class_2960;
import net.minecraft.server.MinecraftServer;

/**
 * 上游 {@code fabric-api-lookup-api-v1 1.6.36+1802ada577}（Minecraft 1.20.1）的
 * {@code net.fabricmc.fabric.impl.lookup.entity.EntityApiLookupImpl}。
 *
 * <p><b>依据</b>：同一个 jar 的 {@code javap -p -s} 与 {@code javap -p -c}（含
 * {@code checkSelfImplementingTypes} 的 {@code BiConsumer} lambda）：全局 {@code LOOKUPS}、
 * {@code REGISTERED_SELVES}（apiClass → 实体类型集合）、{@code checkEntityLookup} 标志、
 * {@code providerMap}、{@code fallbackProviders}。
 *
 * <h2>逐成员（上游字节码原样）</h2>
 *
 * <ul>
 *   <li>{@code find}——{@code requireNonNull(entity, "Entity may not be null.")} →
 *       先过 {@code class_1301.field_6154}（原版「实体有效」判据）→ 按 {@code entity.method_5864()}（类型）
 *       取提供者，命中且结果非 null 直接返回 → 否则按登记顺序问兜底。**无效实体同样会走到兜底**，
 *       不是直接返回 null。</li>
 *   <li>{@code registerForTypes}——{@code requireNonNull(provider, "EntityApiProvider may not be null.")}；
 *       空数组抛 {@code IllegalArgumentException("Must register at least one EntityType instance with an EntityApiProvider.")}；
 *       已登记过的类型保留先登记者并打一行警告。</li>
 *   <li>{@code registerSelf}——把类型按 apiClass 记进 {@code REGISTERED_SELVES}（同步块内 addAll），
 *       再登记「实体自己是 API 类型」的提供者。</li>
 *   <li>{@code checkSelfImplementingTypes(server)}——只在 {@code checkEntityLookup} 为真时跑一次：
 *       对每个登记过的类型在原版主世界 {@code server.method_30002()} 里造一个实体
 *       （{@code type.method_5883(world)}），造不出来抛
 *       {@code NullPointerException("Failed to register self-implementing entities for API class %s. Can not create entity of type %s.")}；
 *       实体类与 apiClass 对不上抛
 *       {@code IllegalArgumentException("Failed to register self-implementing entities. API class %s is not assignable from entity class %s.")}
 *       ——两条消息文本照抄上游。</li>
 * </ul>
 */
public final class EntityApiLookupImpl<A, C> implements EntityApiLookup<A, C> {

    private static final ApiLookupMap<EntityApiLookup<?, ?>> LOOKUPS =
            ApiLookupMap.create(EntityApiLookupImpl::new);

    /** apiClass → 声明「自己就是 API」的实体类型；上游同名字段，同步块内读写。 */
    private static final Map<Class<?>, Set<class_1299<?>>> REGISTERED_SELVES = new HashMap<>();

    /** 自我实现检查是否还没跑过；上游同名字段。 */
    private static boolean checkEntityLookup = true;

    private static final java.util.logging.Logger LOGGER =
            java.util.logging.Logger.getLogger("unimute.fabric.lookup");

    private final class_2960 identifier;
    private final Class<A> apiClass;
    private final Class<C> contextClass;
    private final ApiProviderMap<class_1299<?>, EntityApiProvider<A, C>> providerMap = ApiProviderMap.create();
    private final List<EntityApiProvider<A, C>> fallbackProviders = new CopyOnWriteArrayList<>();

    private EntityApiLookupImpl(class_2960 id, Class<?> apiClass, Class<?> contextClass) {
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
    public static <A, C> EntityApiLookup<A, C> get(class_2960 id, Class<A> apiClass, Class<C> contextClass) {
        return (EntityApiLookup<A, C>) LOOKUPS.getLookup(id, apiClass, contextClass);
    }

    /**
     * 服务端启动时调一次：验证「自己就是 API 类型」的那些实体类型真的能造出满足 apiClass 的实体。
     *
     * <p>铁律：造不出来或类型对不上**直接抛**（上游就是抛，不是打警告）——这类错误只会在第一次
     * 真的需要那个 API 时才暴露，那时现场已经离登记点很远了。
     */
    public static void checkSelfImplementingTypes(MinecraftServer server) {
        if (!checkEntityLookup) {
            return;
        }
        checkEntityLookup = false;
        synchronized (REGISTERED_SELVES) {
            REGISTERED_SELVES.forEach((apiClass, types) -> {
                for (class_1299<?> type : types) {
                    class_1297 entity = type.method_5883(server.method_30002());
                    if (entity == null) {
                        throw new NullPointerException(String.format(
                                "Failed to register self-implementing entities for API class %s. "
                                        + "Can not create entity of type %s.",
                                apiClass.getCanonicalName(), type));
                    }
                    if (!apiClass.isAssignableFrom(entity.getClass())) {
                        throw new IllegalArgumentException(String.format(
                                "Failed to register self-implementing entities. API class %s is not assignable "
                                        + "from entity class %s.",
                                apiClass.getCanonicalName(), entity.getClass().getCanonicalName()));
                    }
                }
            });
        }
    }

    @Override
    public A find(class_1297 entity, C context) {
        Objects.requireNonNull(entity, "Entity may not be null.");
        if (class_1301.field_6154.test(entity)) {
            EntityApiProvider<A, C> provider = providerMap.get(entity.method_5864());
            if (provider != null) {
                A result = provider.find(entity, context);
                if (result != null) {
                    return result;
                }
            }
        }
        for (EntityApiProvider<A, C> fallback : fallbackProviders) {
            A result = fallback.find(entity, context);
            if (result != null) {
                return result;
            }
        }
        return null;
    }

    @Override
    public void registerSelf(class_1299<?>... entityTypes) {
        Objects.requireNonNull(entityTypes, "entityTypes");
        synchronized (REGISTERED_SELVES) {
            REGISTERED_SELVES.computeIfAbsent(apiClass, unused -> new HashSet<>())
                    .addAll(Arrays.asList(entityTypes));
        }
        registerForTypes((entity, context) -> apiClass.isInstance(entity) ? apiClass.cast(entity) : null,
                entityTypes);
    }

    @Override
    public void registerForTypes(EntityApiProvider<A, C> provider, class_1299<?>... entityTypes) {
        Objects.requireNonNull(provider, "EntityApiProvider may not be null.");
        if (entityTypes.length == 0) {
            throw new IllegalArgumentException(
                    "Must register at least one EntityType instance with an EntityApiProvider.");
        }
        for (class_1299<?> type : entityTypes) {
            Objects.requireNonNull(type, "EntityType may not be null.");
            EntityApiProvider<A, C> existing = providerMap.putIfAbsent(type, provider);
            if (existing != null) {
                LOGGER.warning("Entity type " + type + " already has a provider registered for lookup "
                        + identifier + "; keeping the first one and ignoring the new registration.");
            }
        }
    }

    @Override
    public void registerFallback(EntityApiProvider<A, C> fallbackProvider) {
        Objects.requireNonNull(fallbackProvider, "EntityApiProvider may not be null.");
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
    public EntityApiProvider<A, C> getProvider(class_1299<?> entityType) {
        return providerMap.get(entityType);
    }
}
