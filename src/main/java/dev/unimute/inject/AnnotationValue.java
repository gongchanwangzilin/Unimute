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
        if (value instanceof Boolean flag) {
            return new Flag(flag);
        }
        return new Opaque(String.valueOf(value));
    }
}
