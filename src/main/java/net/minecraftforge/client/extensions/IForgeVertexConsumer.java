package net.minecraftforge.client.extensions;

import java.nio.ByteBuffer;
import net.minecraft.class_296;
import net.minecraft.class_4587;
import net.minecraft.class_4588;
import net.minecraft.class_777;
import org.joml.Matrix3f;
import org.joml.Vector3f;

/**
 * {@code VertexConsumer} 的扩展接口（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.extensions.IForgeVertexConsumer}）。
 *
 * <p><b>五个成员全是真值</b>，逐条照抄上游（都是纯内存/位运算，没有渲染副作用）：
 * <ul>
 *   <li>{@code misc(VertexFormatElement, int...)} 上游 {@code return self();}——它有意丢弃 rawData，
 *       只有真正认这个元素的 {@code VertexConsumer} 实现才有内容可存。**照抄这个「什么都不做」**，
 *       因为改成「抛」会让上游本来合法的调用点变成崩溃。</li>
 *   <li>{@code putBulkData} 单色版：转手给原版十参 {@code putBulkData}，颜色乘子全 1、四盏灯同一亮度。</li>
 *   <li>{@code applyBakedLighting}：把烘焙进顶点数据里的 sky/block 亮度与传入值取 {@code max}。</li>
 *   <li>{@code applyBakedNormals}：顶点里非零的字节法线反量化后乘法线矩阵。</li>
 * </ul>
 *
 * <p><b>两处魔法数必须解释</b>（它们来自上游 {@code IQuadTransformer}，本仓没有那个接口）：
 * {@code BLOCK} 顶点格式的布局是 {@code POSITION(0..2 个 int)、COLOR(3)、UV0(4..5)、UV2(6)、NORMAL(7)}，
 * 每格 4 字节，所以 UV2 的字节偏移是 {@code 6 * 4 = 24}、NORMAL 是 {@code 7 * 4 = 28}。
 * 上游写的 {@code IQuadTransformer.UV2 * 4} 与这里等价；{@code applyBakedNormals} 读 {@code 28/29/30}
 * 三个字节也正对应 NORMAL 格里的 x/y/z。
 */
public interface IForgeVertexConsumer {

    /**
     * 消费一个本实现不认识的 {@code VertexFormatElement}。
     *
     * <p>上游原文就是 {@code return self();}——rawData 被**有意**丢弃（需要保留的实现在这里存副本）。
     */
    default class_4588 misc(class_296 element, int... rawData) {
        return (class_4588) this;
    }

    /**
     * 不带逐顶点着色的 {@code putBulkData}：四盏灯用同一个烘焙亮度，颜色乘子除 alpha 外全 1。
     *
     * <p><b>为什么 alpha 要折进乘子数组</b>：上游这条 default 调用的是 Forge 往 {@code VertexConsumer}
     * 上打的一个十参重载（原版没有那个 {@code float alpha}）。真客户端 jar 里 {@code method_22920} 只有九参
     * ——{@code (Pose, BakedQuad, float[], float, float, float, int[], int, boolean)}
     * （映射表 {@code m (…;[FFFF[IIZ)V putBulkData method_22920}），第四个浮点乘子就是**alpha 乘子**。
     * 把 {@code alpha} 放进乘子数组第 4 格，九参原版实现算出的结果与上游十参重载逐位相同；
     * 若这里丢掉 alpha（喂 1.0），半透明面会被画成不透明，而没有任何地方会报错。
     */
    default void putBulkData(class_4587.class_4665 pose, class_777 bakedQuad, float red, float green,
            float blue, float alpha, int packedLight, int packedOverlay, boolean readExistingColor) {
        ((class_4588) this).method_22920(pose, bakedQuad, new float[] {1.0F, 1.0F, 1.0F, alpha},
                red, green, blue, new int[] {packedLight, packedLight, packedLight, packedLight},
                packedOverlay, readExistingColor);
    }

    /** 顶点里烘焙的 sky/block 亮度与传入值取较大者，拼回 {@code blockLight | skyLight << 16}。 */
    default int applyBakedLighting(int packedLight, ByteBuffer data) {
        int blockLight = packedLight & 0xFFFF;
        int skyLight = (packedLight >> 16) & 0xFFFF;
        int offset = 6 * 4;
        int bakedBlockLight = Short.toUnsignedInt(data.getShort(offset));
        int bakedSkyLight = Short.toUnsignedInt(data.getShort(offset + 2));
        blockLight = Math.max(blockLight, bakedBlockLight);
        skyLight = Math.max(skyLight, bakedSkyLight);
        return blockLight | (skyLight << 16);
    }

    /** 顶点里的字节法线反量化为单位向量后乘 {@code normalTransform}；三个字节全 0 表示「没有烘焙法线」，不覆盖。 */
    default void applyBakedNormals(Vector3f generated, ByteBuffer data, Matrix3f normalTransform) {
        int offset = 7 * 4;
        byte nx = data.get(offset);
        byte ny = data.get(offset + 1);
        byte nz = data.get(offset + 2);
        if (nx != 0 || ny != 0 || nz != 0) {
            generated.set(nx / 127f, ny / 127f, nz / 127f);
            generated.mul(normalTransform);
        }
    }
}
