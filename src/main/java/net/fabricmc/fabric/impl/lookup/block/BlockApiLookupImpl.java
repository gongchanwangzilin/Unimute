package net.fabricmc.fabric.impl.lookup.block;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import net.fabricmc.fabric.api.lookup.v1.block.BlockApiLookup;
import net.fabricmc.fabric.api.lookup.v1.custom.ApiLookupMap;
import net.fabricmc.fabric.api.lookup.v1.custom.ApiProviderMap;
import net.minecraft.class_1937;
import net.minecraft.class_2248;
import net.minecraft.class_2338;
import net.minecraft.class_2586;
import net.minecraft.class_2591;
import net.minecraft.class_2680;
import net.minecraft.class_2960;

/**
 * 上游 {@code fabric-api-lookup-api-v1 1.6.36+1802ada577}（Minecraft 1.20.1）的
 * {@code net.fabricmc.fabric.impl.lookup.block.BlockApiLookupImpl}。
 *
 * <p><b>依据</b>：同一个 jar 的 {@code javap -p -s} 与 {@code javap -p -c}；原版字段表取自
 * {@code libs/minecraft-1.20.1-intermediary.jar}（{@code class_1937.method_8320} = 取方块状态、
 * {@code method_8321} = 取方块实体、{@code class_2680.method_31709} = 有没有方块实体、
 * {@code method_26204} = 所属方块、{@code class_2586.method_11010} = 缓存的方块状态、
 * {@code class_2591.field_19315} = 该类型支持的方块集合，private）。
 *
 * <h2>逐成员</h2>
 *
 * <ul>
 *   <li>{@code get}——委托 {@link ApiLookupMap}，同一三元组返回同一实例（上游 {@code LOOKUPS} 字段）。</li>
 *   <li>{@code find}——上游字节码原样：两条 {@code requireNonNull}（{@code "World may not be null."} /
 *       {@code "BlockPos may not be null."}）→ 方块实体为空时按需补状态与方块实体 → 方块实体非空而状态为空时用缓存的
 *       状态 → 按方块取提供者 → 取不到返回 null → 仍为 null 时按登记顺序问兜底。</li>
 *   <li>{@code registerForBlocks}——空数组抛 {@code IllegalArgumentException}
 *       （{@code "Must register at least one Block instance with a BlockApiProvider."}），
 *       方块为 null 抛 NPE（{@code "Encountered null block while registering a block API provider mapping."}），
 *       已登记过的方块保留先登记者并打一行警告。</li>
 *   <li>{@code registerForBlockEntities}——把 {@code (方块实体, 上下文)} 包成 {@code BlockApiProvider}，
 *       按该类型支持的方块逐个登记；方块集合读的是原版 {@code class_2591.field_19315}（private，反射读，
 *       上游经 mixin 访问器读同一个字段）。</li>
 *   <li>{@code registerSelf}——对这些类型支持的每个方块登记「方块实体自己是提供者」的判据；
 *       判据放在 {@code find} 时做（与上游「登记时造探针实例判 instanceof」等价，差异见接口 javadoc）。</li>
 *   <li>{@code registerFallback}——追加到兜底列表（上游是 {@code List}，遍历顺序即登记顺序）。</li>
 * </ul>
 */
public final class BlockApiLookupImpl<A, C> implements BlockApiLookup<A, C> {

    /** 全局查找表：同一「标识符 + apiClass + contextClass」只建一次（上游 {@code LOOKUPS} 字段）。 */
    private static final ApiLookupMap<BlockApiLookup<?, ?>> LOOKUPS =
            ApiLookupMap.create(BlockApiLookupImpl::new);

    /** 警告出口：重复登记不覆盖、也不静默，用 JDK 自带日志写一行。 */
    private static final java.util.logging.Logger LOGGER =
            java.util.logging.Logger.getLogger("unimute.fabric.lookup");

    private final class_2960 identifier;
    private final Class<A> apiClass;
    private final Class<C> contextClass;
    private final ApiProviderMap<class_2248, BlockApiProvider<A, C>> providerMap = ApiProviderMap.create();
    private final List<BlockApiProvider<A, C>> fallbackProviders = new CopyOnWriteArrayList<>();

    private BlockApiLookupImpl(class_2960 id, Class<?> apiClass, Class<?> contextClass) {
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
    public static <A, C> BlockApiLookup<A, C> get(class_2960 id, Class<A> apiClass, Class<C> contextClass) {
        return (BlockApiLookup<A, C>) LOOKUPS.getLookup(id, apiClass, contextClass);
    }

    @Override
    public A find(class_1937 world, class_2338 pos, class_2680 state, class_2586 blockEntity, C context) {
        Objects.requireNonNull(world, "World may not be null.");
        Objects.requireNonNull(pos, "BlockPos may not be null.");

        class_2680 effectiveState = state;
        class_2586 effectiveBlockEntity = blockEntity;
        if (effectiveBlockEntity == null) {
            if (effectiveState == null) {
                effectiveState = world.method_8320(pos);
            }
            if (effectiveState.method_31709()) {
                effectiveBlockEntity = world.method_8321(pos);
            }
        } else if (effectiveState == null) {
            effectiveState = effectiveBlockEntity.method_11010();
        }

        BlockApiProvider<A, C> provider = getProvider(effectiveState.method_26204());
        A result = null;
        if (provider != null) {
            result = provider.find(world, pos, effectiveState, effectiveBlockEntity, context);
        }
        if (result == null) {
            for (BlockApiProvider<A, C> fallback : fallbackProviders) {
                result = fallback.find(world, pos, effectiveState, effectiveBlockEntity, context);
                if (result != null) {
                    break;
                }
            }
        }
        return result;
    }

    @Override
    public void registerSelf(class_2591<?>... blockEntityTypes) {
        Objects.requireNonNull(blockEntityTypes, "blockEntityTypes");
        for (class_2591<?> type : blockEntityTypes) {
            for (class_2248 block : blocksOf(type)) {
                registerForBlocks((world, pos, state, blockEntity, context) -> {
                    if (blockEntity instanceof BlockApiProvider<?, ?>) {
                        @SuppressWarnings("unchecked")
                        BlockApiProvider<A, C> self = (BlockApiProvider<A, C>) blockEntity;
                        return self.find(world, pos, state, blockEntity, context);
                    }
                    return null;
                }, block);
            }
        }
    }

    @Override
    public void registerForBlocks(BlockApiProvider<A, C> provider, class_2248... blocks) {
        Objects.requireNonNull(provider, "BlockApiProvider may not be null.");
        if (blocks.length == 0) {
            throw new IllegalArgumentException(
                    "Must register at least one Block instance with a BlockApiProvider.");
        }
        for (class_2248 block : blocks) {
            Objects.requireNonNull(block,
                    "Encountered null block while registering a block API provider mapping.");
            BlockApiProvider<A, C> existing = providerMap.putIfAbsent(block, provider);
            if (existing != null) {
                LOGGER.warning("Block " + block + " already has a provider registered for lookup "
                        + identifier + "; keeping the first one and ignoring the new registration.");
            }
        }
    }

    @Override
    public void registerForBlockEntities(BlockEntityApiProvider<A, C> provider, class_2591<?>... blockEntityTypes) {
        Objects.requireNonNull(provider, "BlockEntityApiProvider may not be null.");
        Objects.requireNonNull(blockEntityTypes, "blockEntityTypes");
        for (class_2591<?> type : blockEntityTypes) {
            registerForBlocks((world, pos, state, blockEntity, context) -> blockEntity != null
                    ? provider.find(blockEntity, context)
                    : null, blocksOf(type).toArray(new class_2248[0]));
        }
    }

    @Override
    public void registerFallback(BlockApiProvider<A, C> fallbackProvider) {
        Objects.requireNonNull(fallbackProvider, "BlockApiProvider may not be null.");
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
    public BlockApiProvider<A, C> getProvider(class_2248 block) {
        return providerMap.get(block);
    }

    /**
     * 这个方块实体类型支持哪些方块：读原版 {@code class_2591.field_19315}。
     *
     * <p>字段是 private，上游经 mixin 访问器读它；我们改不了原版字节码，只能反射读同一个字段。
     * 读不到就抛（索引与运行期原版类不是同一版），不返回空集合——空集合会让登记静默失效。
     */
    @SuppressWarnings("unchecked")
    private static Set<class_2248> blocksOf(class_2591<?> type) {
        Objects.requireNonNull(type, "blockEntityType");
        try {
            Field field = BlocksField.INSTANCE;
            return (Set<class_2248>) field.get(type);
        } catch (IllegalAccessException | RuntimeException denied) {
            throw new IllegalStateException(
                    dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED
                            + " 读不到 class_2591.field_19315（方块实体类型支持的方块集合）："
                            + denied.getClass().getName() + ": " + denied.getMessage()
                            + "。上游经 mixin 访问器读同一个字段，我们只能反射（全仓仅此一处反射读它）；"
                            + "索引与运行期原版类不是同一版时会出现这条。这里不返回空集合——"
                            + "空集合会让 registerForBlockEntities/registerSelf 静默登记不上任何方块",
                    denied);
        }
    }

    /** {@code class_2591.field_19315}：只解析一次。 */
    private static final class BlocksField {

        private static final Field INSTANCE = resolve();

        private static Field resolve() {
            try {
                Field found = class_2591.class.getDeclaredField("field_19315");
                found.setAccessible(true);
                return found;
            } catch (NoSuchFieldException missing) {
                throw new IllegalStateException(
                        dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED
                                + " class_2591 里没有 field_19315（方块实体类型的方块集合）："
                                + "索引与运行期原版类不是同一版。这里不返回空集合——"
                                + "空集合会让 registerForBlockEntities/registerSelf 静默登记不上任何方块",
                        missing);
            }
        }

        private BlocksField() {
        }
    }

}
