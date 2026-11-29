package dev.unimute.inject;

import java.util.List;
import java.util.Map;
import org.objectweb.asm.Type;

/**
 * 注解元素值的通用载体：只保留"从字节码里读到的样子"，不做类型猜测。
 *
 * <p>ASM 的注解回调会把类字面量给成 {@link Type}、枚举给成常量名、数组与嵌套注解各自回调，
 * 这里逐个形态保留：{@link Text}（字符串与类字面量描述符）、{@link Numeric}、{@link Flag}、
 * {@link Enumeration}、{@link Sequence}、{@link Nested}。读不出形态的值进 {@link Opaque}，
 * 不强行塞成字符串——那会让 {@code Text} 不再代表"注解里写的确实是字符串"。
 */
sealed interface AnnotationValue {

    record Text(String value) implements AnnotationValue {}

    record Numeric(long value) implements AnnotationValue {}

    /**
     * 浮点注解值（{@code float}/{@code double} 元素）。
     *
     * <p>此前这两类落进 {@link Opaque}（只有 {@code String.valueOf} 的文本），{@code @Constant} 的
     * {@code doubleValue}/{@code floatValue} 判别式于是只能靠"再解析一遍字符串"才拿得到——那等于给
     * 浮点值定义第二套读取口径。{@code float} 按规范无损加宽成 {@code double} 存：{@code 0.1f} 加宽后
     * 与 {@code (double) 0.1f} 逐位相同，比较时加宽同一个常量即可，不会引入新误差。
     */
    record Real(double value) implements AnnotationValue {}

    record Flag(boolean value) implements AnnotationValue {}

    record Enumeration(String constant) implements AnnotationValue {}

    record Sequence(List<AnnotationValue> values) implements AnnotationValue {
        public Sequence {
            values = List.copyOf(values);
        }
    }

    record Nested(Map<String, AnnotationValue> elements) implements AnnotationValue {
        public Nested {
            elements = Map.copyOf(elements);
        }
    }

    record Opaque(String text) implements AnnotationValue {}

    /** ASM {@code AnnotationVisitor.visit} 的取值转换。 */
    static AnnotationValue convert(Object value) {
        if (value instanceof Type type) {
            return new Text(type.getDescriptor());
        }
        if (value instanceof String text) {
            return new Text(text);
        }
        if (value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte) {
            return new Numeric(((Number) value).longValue());
        }
        if (value instanceof Float || value instanceof Double) {
            return new Real(((Number) value).doubleValue());
        }
        if (value instanceof Boolean flag) {
            return new Flag(flag);
        }
        return new Opaque(String.valueOf(value));
    }
}
