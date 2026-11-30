package net.minecraftforge.client;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.class_1921;

/**
 * 区块渲染类型的有序不可变集合（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.ChunkRenderTypeSet}）。
 *
 * <p>上游用 {@code BitSet} 按「渲染类型在 {@code RenderType.chunkBufferLayers()} 里的位置」存：
 * 查一个类型 O(1)、并/交都是位运算。语料在方法体里调 {@code contains}（9 个类）、{@code none}/{@code of}/
 * {@code all}/{@code isEmpty}/{@code iterator}（各 1–3 个类），所以这些必须真行为——
 * 一个空集合冒充 {@code none()} 会让「这个区块要画哪些层」判错，直接表现为方块不渲染。
 *
 * <p><b>一处上游依赖是我们没有的</b>：{@code RenderType#getChunkLayerId()} 是 Forge 注入到原版
 * {@code class_1921} 上的方法（原版 jar 的 {@code class_1921} 里没有它，只有静态的
 * {@code method_22720 chunkBufferLayers()}）。上游那个字段就是「本类型在 chunkBufferLayers 里的下标，
 * 不是区块层就 -1」。这里按同一份 {@code chunkBufferLayers()} 现算并缓存（身份表），语义相同：
 * 不在列表里就是 -1，下标就是位号。
 */
public sealed class ChunkRenderTypeSet implements Iterable<class_1921> {

    private static final List<class_1921> CHUNK_RENDER_TYPES_LIST = class_1921.method_22720();
    private static final class_1921[] CHUNK_RENDER_TYPES = CHUNK_RENDER_TYPES_LIST.toArray(new class_1921[0]);

    /** 渲染类型实例 → 区块层下标（{@code -1} = 不是区块层）。上游是每个实例上的一个字段，这里挂在身份表上。 */
    private static final Map<class_1921, Integer> CHUNK_LAYER_IDS = Collections.synchronizedMap(new WeakHashMap<>());

    private static final ChunkRenderTypeSet NONE = new None();
    private static final ChunkRenderTypeSet ALL = new All();

    public static ChunkRenderTypeSet none() {
        return NONE;
    }

    public static ChunkRenderTypeSet all() {
        return ALL;
    }

    public static ChunkRenderTypeSet of(class_1921... renderTypes) {
        return of(Arrays.asList(renderTypes));
    }

    public static ChunkRenderTypeSet of(Collection<class_1921> renderTypes) {
        if (renderTypes.isEmpty()) {
            return none();
        }
        return build((Iterable<class_1921>) renderTypes);
    }

    private static ChunkRenderTypeSet build(Iterable<class_1921> renderTypes) {
        BitSet bits = new BitSet();
        for (class_1921 renderType : renderTypes) {
            int index = chunkLayerId(renderType);
            if (index < 0) {
                throw new IllegalArgumentException(
                        "Attempted to create chunk render type set with a non-chunk render type: " + renderType);
            }
            bits.set(index);
        }
        return new ChunkRenderTypeSet(bits);
    }

    public static ChunkRenderTypeSet union(ChunkRenderTypeSet... sets) {
        return union(Arrays.asList(sets));
    }

    public static ChunkRenderTypeSet union(Collection<ChunkRenderTypeSet> sets) {
        if (sets.isEmpty()) {
            return none();
        }
        return union((Iterable<ChunkRenderTypeSet>) sets);
    }

    public static ChunkRenderTypeSet union(Iterable<ChunkRenderTypeSet> sets) {
        BitSet bits = new BitSet();
        for (ChunkRenderTypeSet set : sets) {
            bits.or(set.bits);
        }
        return new ChunkRenderTypeSet(bits);
    }

    public static ChunkRenderTypeSet intersection(ChunkRenderTypeSet... sets) {
        return intersection(Arrays.asList(sets));
    }

    public static ChunkRenderTypeSet intersection(Collection<ChunkRenderTypeSet> sets) {
        if (sets.isEmpty()) {
            return all();
        }
        return intersection((Iterable<ChunkRenderTypeSet>) sets);
    }

    public static ChunkRenderTypeSet intersection(Iterable<ChunkRenderTypeSet> sets) {
        BitSet bits = new BitSet();
        bits.set(0, CHUNK_RENDER_TYPES.length);
        for (ChunkRenderTypeSet set : sets) {
            bits.and(set.bits);
        }
        return new ChunkRenderTypeSet(bits);
    }

    private final BitSet bits;

    private ChunkRenderTypeSet(BitSet bits) {
        this.bits = bits;
    }

    public boolean isEmpty() {
        return bits.isEmpty();
    }

    public boolean contains(class_1921 renderType) {
        int id = chunkLayerId(renderType);
        return id >= 0 && bits.get(id);
    }

    @Override
    public Iterator<class_1921> iterator() {
        return new IteratorImpl();
    }

    /** 上游返回 guava {@code ImmutableList}；这里返回不可变 {@code List}（描述符同为 {@code ()Ljava/util/List;}）。 */
    public List<class_1921> asList() {
        return Collections.unmodifiableList(Arrays.asList(toArray()));
    }

    private class_1921[] toArray() {
        class_1921[] selected = new class_1921[bits.cardinality()];
        int at = 0;
        for (int index = bits.nextSetBit(0); index >= 0; index = bits.nextSetBit(index + 1)) {
            selected[at++] = CHUNK_RENDER_TYPES[index];
        }
        return selected;
    }

    /** 上游 {@code RenderType#getChunkLayerId()}（Forge 注入的成员，原版没有）：按 {@code chunkBufferLayers} 现算并缓存。 */
    private static int chunkLayerId(class_1921 renderType) {
        if (renderType == null) {
            return -1;
        }
        Integer cached = CHUNK_LAYER_IDS.get(renderType);
        if (cached != null) {
            return cached;
        }
        int id = -1;
        for (int i = 0; i < CHUNK_RENDER_TYPES.length; i++) {
            if (CHUNK_RENDER_TYPES[i] == renderType) {
                id = i;
                break;
            }
        }
        CHUNK_LAYER_IDS.put(renderType, id);
        return id;
    }

    private final class IteratorImpl implements Iterator<class_1921> {

        private int index = bits.nextSetBit(0);

        @Override
        public boolean hasNext() {
            return index >= 0;
        }

        @Override
        public class_1921 next() {
            class_1921 renderType = CHUNK_RENDER_TYPES[index];
            index = bits.nextSetBit(index + 1);
            return renderType;
        }
    }

    private static final class None extends ChunkRenderTypeSet {

        private None() {
            super(new BitSet());
        }

        @Override
        public boolean isEmpty() {
            return true;
        }

        @Override
        public boolean contains(class_1921 renderType) {
            return false;
        }

        @Override
        public Iterator<class_1921> iterator() {
            return Collections.emptyIterator();
        }

        @Override
        public List<class_1921> asList() {
            return List.of();
        }
    }

    private static final class All extends ChunkRenderTypeSet {

        private All() {
            super(allBits());
        }

        @Override
        public boolean contains(class_1921 renderType) {
            return chunkLayerId(renderType) >= 0;
        }

        @Override
        public boolean isEmpty() {
            return false;
        }

        @Override
        public Iterator<class_1921> iterator() {
            return CHUNK_RENDER_TYPES_LIST.iterator();
        }

        @Override
        public List<class_1921> asList() {
            return CHUNK_RENDER_TYPES_LIST;
        }

        private static BitSet allBits() {
            BitSet bits = new BitSet();
            bits.set(0, CHUNK_RENDER_TYPES.length);
            return bits;
        }
    }
}
