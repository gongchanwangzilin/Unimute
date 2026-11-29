package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Type;

/**
 * 入口点参数的数组形态：维度必须一位不少地保留。
 *
 * <p>为什么这条必须有：{@code Type.getElementType()} 剥掉的是**全部**维度（{@code [[I} 的元素类型是
 * {@code I}）。按「元素类型 + 一层数组」构造，{@code int[][]} 会变成 {@code int[]}，反射调用当场
 * {@code IllegalArgumentException}，而报错只说参数不匹配、完全不指向这里。同一族的错误今天已经让真启动
 * 崩在 {@code aaload} 上（{@code class_2244#method_30836}），所以数组维度单独钉一条用例。
 */
class EntrypointArrayParameterShapeTest {

    @Test
    void twoDimensionalIntArrayKeepsBothDimensions() {
        assertEquals(int[][].class, EntrypointInvoker.arrayClass(int.class, 2));
    }

    @Test
    void twoDimensionalObjectArrayKeepsBothDimensions() {
        assertEquals(String[][].class, EntrypointInvoker.arrayClass(String.class, 2));
    }

    @Test
    void threeDimensionalDoubleArrayKeepsAllDimensions() {
        assertEquals(double[][][].class, EntrypointInvoker.arrayClass(double.class, 3));
    }

    /** 维度数直接来自描述符：ASM 数出来的维度不许在中途被抹成 1。 */
    @Test
    void dimensionsComeFromDescriptorNotFromElementType() {
        Type arrayType = Type.getType("[[I");
        assertEquals(2, arrayType.getDimensions());
        assertEquals(int[][].class, EntrypointInvoker.arrayClass(int.class, arrayType.getDimensions()));
    }

    @Test
    void nonArrayDimensionIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> EntrypointInvoker.arrayClass(int.class, 0));
    }

    @Test
    void oneDimensionalArrayStillWorks() {
        assertTrue(EntrypointInvoker.arrayClass(int.class, 1).isArray());
        assertEquals(int[].class, EntrypointInvoker.arrayClass(int.class, 1));
    }
}
