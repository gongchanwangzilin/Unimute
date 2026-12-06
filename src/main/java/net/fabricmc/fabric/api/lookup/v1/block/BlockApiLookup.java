package net.fabricmc.fabric.api.lookup.v1.block;

import java.util.function.BiFunction;
import net.fabricmc.fabric.impl.lookup.block.BlockApiLookupImpl;
import net.minecraft.class_1937;
import net.minecraft.class_2248;
import net.minecraft.class_2338;
import net.minecraft.class_2586;
import net.minecraft.class_2591;
import net.minecraft.class_2680;
import net.minecraft.class_2960;

/**
 * 上游 {@code fabric-api-lookup-api-v1 1.6.36+1802ada577}（Minecraft 1.20.1）的 {@code BlockApiLookup}。
 *
 * <p><b>依据</b>：{@code fabric-api-lookup-api-v1-1.6.36+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}（含 {@code impl/lookup/block/BlockApiLookupImpl} 的方法体）。
 *
 * <h2>对齐情况：11 个成员全部实现，无抛</h2>
 *
 * <ul>
 *   <li>{@code get}、{@code getId}、{@code apiClass}、{@code contextClass}——按「标识符 + apiClass + contextClass」
 *       三元组去重（上游 {@code ApiLookupMap}）；同一三元组两次 {@code get} 拿到同一个查找对象，
 *       不同类对同一标识符会被拒（上游 {@code IllegalStateException}，消息照抄）。</li>
 *   <li>{@code find(world, pos, context)}——上游字节码就是转发到五参那条、状态与方块实体传 {@code null}。</li>
 *   <li>{@code find(world, pos, state, blockEntity, context)}——见实现类：空参补齐、按方块取提供者、
 *       取不到再按登记顺序问 fallback。</li>
 *   <li>{@code registerForBlocks} / {@code registerForBlockEntities} / {@code registerSelf} /
 *       {@code registerFallback} / {@code getProvider}——见实现类。</li>
 *   <li>{@code registerForBlockEntity}（默认方法）——上游把 {@code BiFunction} 包成
 *       {@code BlockEntityApiProvider} 后转发，这里照做。</li>
 * </ul>
 *
 * <h2>与上游的一处实现差异（写明，不藏）</h2>
 *
 * <p>{@code registerSelf} 上游会为每个方块实体类型造一个探针实例（{@code type.instantiate(BlockPos.ORIGIN, 默认状态)}）
 * 来判它是否实现 {@link BlockApiProvider}；我们改成在 {@code find} 时判 {@code blockEntity instanceof BlockApiProvider}。
 * 判据相同（同一个接口），差别只在于「何时判」：注销/替换实例这类运行期变化在我们这边会立刻生效，
 * 上游那边固化在登记时刻。
 */
public interface BlockApiLookup<A, C> {

    /** 按三元组取（或建）一个查找对象。 */
    static <A, C> BlockApiLookup<A, C> get(class_2960 id, Class<A> apiClass, Class<C> contextClass) {
        return BlockApiLookupImpl.get(id, apiClass, contextClass);
    }

    /** 便捷查法：状态与方块实体由实现补齐（上游字节码原样传给五参那条 {@code null, null}）。 */
    default A find(class_1937 world, class_2338 pos, C context) {
        return find(world, pos, null, null, context);
    }

    /** 在某个位置查 API；状态/方块实体可省略，由实现补。 */
    A find(class_1937 world, class_2338 pos, class_2680 state, class_2586 blockEntity, C context);

    /** 让这些方块实体类型「自己就是提供者」（实现 {@link BlockApiProvider} 的方块实体）。 */
    void registerSelf(class_2591<?>... blockEntityTypes);

    /** 给这些方块登记同一个提供者。 */
    void registerForBlocks(BlockApiProvider<A, C> provider, class_2248... blocks);

    /** 给这个方块实体类型登记提供者（上游默认方法：包成 {@code BlockEntityApiProvider} 再转发）。 */
    @SuppressWarnings("unchecked")
    default <T extends class_2586> void registerForBlockEntity(BiFunction<? super T, C, A> provider,
            class_2591<T> blockEntityType) {
        registerForBlockEntities((blockEntity, context) -> provider.apply((T) blockEntity, context),
                blockEntityType);
    }

    /** 给这些方块实体类型登记同一个提供者。 */
    void registerForBlockEntities(BlockEntityApiProvider<A, C> provider, class_2591<?>... blockEntityTypes);

    /** 登记兜底提供者：方块自己没登记时按登记顺序问它们。 */
    void registerFallback(BlockApiProvider<A, C> fallbackProvider);

    /** 本查找对象的标识符。 */
    class_2960 getId();

    /** API 类型。 */
    Class<A> apiClass();

    /** 上下文类型。 */
    Class<C> contextClass();

    /** 这个方块登记的提供者（不含兜底；兜底由 {@code find} 在取不到时按顺序问）。 */
    BlockApiProvider<A, C> getProvider(class_2248 block);

    /** 按「世界 + 位置 + 状态 + 方块实体 + 上下文」产出 API 实例。 */
    interface BlockApiProvider<A, C> {

        A find(class_1937 world, class_2338 pos, class_2680 state, class_2586 blockEntity, C context);
    }

    /** 按「方块实体 + 上下文」产出 API 实例。 */
    interface BlockEntityApiProvider<A, C> {

        A find(class_2586 blockEntity, C context);
    }
}
