package net.minecraftforge.client.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import com.google.common.collect.ImmutableList;
import net.minecraft.class_290;
import net.minecraft.class_293;
import net.minecraft.class_296;
import net.minecraft.class_777;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.model.IQuadTransformer}（上游源码
 * {@code forge-1.20.1-47.4.28-sources.jar}，逐行抄在方法上）。
 *
 * <p>对一个 {@link class_777}（{@code BakedQuad}）的顶点数组做原地变换：把变换写进 {@code int[] vertices}，
 * 不改模型、不新建资源。模组拿它做顶点色/UV/法线的批处理改写，典型用法是
 * {@code IQuadTransformer.andThen(...)} 串两条、再 {@code process(List)} 一次性出结果集。
 *
 * <p>常量是**真的按原版顶点格式算出来的**，不是抄来的数字：{@code class_290.field_1590} 就是
 * {@code DefaultVertexFormat.BLOCK}（mojmap→intermediary 映射表 {@code libs/maps/mojmap-intermediary-a577a487.tiny}
 * 里 {@code BLOCK→field_1590}；{@code libs/maps/mojmap-srg-780bea7c.tiny} 里 {@code BLOCK→f_85811_}，与上游源码
 * 用的是同一个字段）。偏移由元素表逐项累加 {@code getByteSize()} 得到——上游调的是 Forge 补丁给
 * {@code VertexFormat} 加的 {@code getOffset(int)}，那个方法在**原版** {@code class_293} 上不存在
 * （{@code javap -p libs/minecraft-1.20.1-intermediary.jar} 里 {@code class_293} 只有
 * {@code method_1359()I}={@code getIntegerSize}、{@code method_1357()}= {@code getElements}），
 * 而累加结果与 Forge 的 {@code offsets}[index] 是同一份定义（{@code offsets} 就是前缀和）。
 *
 * <p><b>已实现</b>：7 个常量（{@code STRIDE}、{@code POSITION}、{@code COLOR}、{@code UV0}、{@code UV1}、
 * {@code UV2}、{@code NORMAL}），{@code processInPlace(BakedQuad)} 之外的 4 条默认方法
 * （{@code processInPlace(List)}、{@code process(BakedQuad)}、{@code process(List)}、{@code andThen}）。
 *
 * <p><b>未实现 / 与上游不等价的一处</b>：上游 {@code copy(BakedQuad)} 调用
 * {@code new BakedQuad(vertices, tint, direction, sprite, shade, hasAmbientOcclusion)} 并读
 * {@code quad.hasAmbientOcclusion()} —— 这两个成员是 **Forge 给 {@code BakedQuad} 打的补丁**，
 * 原版 {@code class_777} 上没有：{@code javap -p} 只有五参构造器
 * {@code (int[], int, class_2350, class_1058, boolean)} 与 {@code field_22441 boolean}，
 * {@code libs/maps/mojmap-intermediary-a577a487.tiny} 里该类也只有 5 个字段、无 AO 位。
 * 我们的宿主不补丁原版类，所以这里按原版形态复制：{@code shade} 位用 {@code method_24874()}
 * （{@code isShade}）取，AO 位随 {@code class_777} 一起不存在——复制出来的 quad 在 AO 这一位上是
 * 「原版没有这个概念」，不是我们置成 false。
 */
public interface IQuadTransformer {

    /** 一个顶点的整数长度（{@code class_290.field_1590.method_1359()} = {@code getIntegerSize()}，BLOCK 为 8）。 */
    int STRIDE = class_290.field_1590.method_1359();

    /** 位置元素在顶点里的整数偏移（BLOCK 为 0）。 */
    int POSITION = findOffset(class_290.field_1587);

    /** 颜色元素在顶点里的整数偏移（BLOCK 为 3）。 */
    int COLOR = findOffset(class_290.field_1581);

    /** 第一套 UV 在顶点里的整数偏移（BLOCK 为 4）。 */
    int UV0 = findOffset(class_290.field_1591);

    /** 第二套 UV 在顶点里的整数偏移（BLOCK 为 5）。 */
    int UV1 = findOffset(class_290.field_1583);

    /** 光照 UV 在顶点里的整数偏移（BLOCK 为 6）。 */
    int UV2 = findOffset(class_290.field_20886);

    /** 法线在顶点里的整数偏移（BLOCK 为 7）。 */
    int NORMAL = findOffset(class_290.field_1579);

    /** 原地改写一个 quad 的顶点数组。这是本接口唯一的抽象方法（{@code andThen} 的 lambda 靠它）。 */
    void processInPlace(class_777 quad);

    /** 逐个原地改写。 */
    default void processInPlace(List<class_777> quads) {
        for (class_777 quad : quads) {
            processInPlace(quad);
        }
    }

    /** 复制一份再改写，原 quad 不动。 */
    default class_777 process(class_777 quad) {
        class_777 copy = copy(quad);
        processInPlace(copy);
        return copy;
    }

    /** 逐条复制再改写，返回**新**列表（上游 {@code stream().map(copy).peek(...).toList()}，同样不改输入）。 */
    default List<class_777> process(List<class_777> inputs) {
        List<class_777> output = new ArrayList<>(inputs.size());
        for (class_777 quad : inputs) {
            class_777 copy = copy(quad);
            processInPlace(copy);
            output.add(copy);
        }
        return List.copyOf(output);
    }

    /** 串联两条变换：先自己、后 {@code other}，写在同一个 quad 上。 */
    default IQuadTransformer andThen(IQuadTransformer other) {
        return quad -> {
            processInPlace(quad);
            other.processInPlace(quad);
        };
    }

    /** 顶点数组按原版 {@code class_777} 的五参构造器复制；AO 位见类注释（原版没有这一位）。 */
    private static class_777 copy(class_777 quad) {
        int[] vertices = quad.method_3357();
        return new class_777(Arrays.copyOf(vertices, vertices.length), quad.method_3359(), quad.method_3358(),
                quad.method_35788(), quad.method_24874());
    }

    /**
     * 元素在 BLOCK 顶点格式里的**整数**偏移：前缀字节和 / 4。
     *
     * <p>上游是 {@code DefaultVertexFormat.BLOCK.getOffset(index) / 4}；那个 {@code getOffset} 是 Forge 补丁，
     * 原版 {@code class_293} 没有，所以这里按 {@code offsets} 的定义（各元素 {@code getByteSize()} 的前缀和）算，
     * 结果相同。
     *
     * @return 元素不在该格式里时返回 {@code -1}（上游同一行为，不兜底成 0——0 会让「没这个元素」
     *         看起来像「在偏移 0 上」）
     */
    private static int findOffset(class_296 element) {
        class_293 format = class_290.field_1590;
        ImmutableList<class_296> elements = format.method_1357();
        int index = elements.indexOf(element);
        if (index < 0) {
            return -1;
        }
        int byteOffset = 0;
        for (int i = 0; i < index; i++) {
            byteOffset += elements.get(i).method_1387();
        }
        return byteOffset / 4;
    }
}
