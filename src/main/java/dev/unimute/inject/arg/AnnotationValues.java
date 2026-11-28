package dev.unimute.inject.arg;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 一个注解的元素集合，按元素名取值。
 *
 * <p>取值入口只回答"注解里有没有这个元素、值是什么"，不替调用方兜底：缺元素返回空 Optional，
 * 由解析器决定这是拒绝还是可省。{@link #names()} 按名字排序，保证遍历顺序与字节码里的写入顺序无关。
 *
 * <p>嵌套注解（{@code slice}、{@code at}）与数组（{@code method}）各自递归成
 * {@link AnnotationValues} / {@link List}，不会被压成字符串。
 */
final class AnnotationValues {

    private final Map<String, Object> values;

    private AnnotationValues(Map<String, Object> values) {
        this.values = Collections.unmodifiableMap(new TreeMap<>(values));
    }

    /** 全部元素名，升序。 */
    Set<String> names() {
        return new TreeSet<>(values.keySet());
    }

    /** 单值文本元素；空串视为未声明。序列不在此列——那是 {@link #texts(String)}。 */
    Optional<String> text(String name) {
        Object value = values.get(name);
        if (value instanceof String text && !text.isBlank()) {
            return Optional.of(text);
        }
        return Optional.empty();
    }

    /** 文本或枚举常量。 */
    Optional<String> atom(String name) {
        Object value = values.get(name);
        if (value instanceof String text) {
            return Optional.of(text);
        }
        if (value instanceof EnumValue enumeration) {
            return Optional.of(enumeration.constant());
        }
        return Optional.empty();
    }

    /** 字符串数组元素，允许写成单值或数组；非文本元素不会被冒充成文本。 */
    List<String> texts(String name) {
        List<String> collected = new ArrayList<>();
        collectTexts(values.get(name), collected);
        return List.copyOf(collected);
    }

    /** 整数元素。 */
    OptionalInt number(String name) {
        Object value = values.get(name);
        if (value instanceof Number number) {
            return OptionalInt.of(number.intValue());
        }
        return OptionalInt.empty();
    }

    /** 布尔元素。 */
    Optional<Boolean> flag(String name) {
        Object value = values.get(name);
        if (value instanceof Boolean flag) {
            return Optional.of(flag);
        }
        return Optional.empty();
    }

    /** 嵌套注解元素。 */
    Optional<AnnotationValues> nested(String name) {
        Object value = values.get(name);
        if (value instanceof AnnotationValues annotation) {
            return Optional.of(annotation);
        }
        return Optional.empty();
    }

    /** 枚举常量元素。 */
    Optional<EnumValue> enumeration(String name) {
        Object value = values.get(name);
        if (value instanceof EnumValue enumeration) {
            return Optional.of(enumeration);
        }
        return Optional.empty();
    }

    private static void collectTexts(Object value, List<String> sink) {
        if (value instanceof String text) {
            sink.add(text);
            return;
        }
        if (value instanceof EnumValue enumeration) {
            sink.add(enumeration.constant());
            return;
        }
        if (value instanceof org.objectweb.asm.Type type) {
            sink.add(type.getDescriptor());
            return;
        }
        if (value instanceof List<?> items) {
            for (Object item : items) {
                collectTexts(item, sink);
            }
        }
    }

    /**
     * 收集一个注解的全部元素。嵌套注解与数组各自递归：数组在 {@code visitEnd} 时成为一个
     * {@link List}，嵌套注解成为另一个 {@link AnnotationValues}。
     */
    static AnnotationVisitor visitor(Consumer<AnnotationValues> sink) {
        Map<String, Object> collected = new TreeMap<>();
        return new AnnotationVisitor(Opcodes.ASM9) {
            @Override
            public void visit(String name, Object value) {
                collected.put(name, value);
            }

            @Override
            public void visitEnum(String name, String descriptor, String value) {
                collected.put(name, new EnumValue(descriptor, value));
            }

            @Override
            public AnnotationVisitor visitAnnotation(String name, String descriptor) {
                return visitor(nested -> collected.put(name, nested));
            }

            @Override
            public AnnotationVisitor visitArray(String name) {
                List<Object> items = new ArrayList<>();
                return new AnnotationVisitor(Opcodes.ASM9) {
                    @Override
                    public void visit(String elementName, Object value) {
                        items.add(value);
                    }

                    @Override
                    public void visitEnum(String elementName, String descriptor, String value) {
                        items.add(new EnumValue(descriptor, value));
                    }

                    @Override
                    public AnnotationVisitor visitAnnotation(String elementName, String descriptor) {
                        return visitor(nested -> items.add(nested));
                    }

                    @Override
                    public void visitEnd() {
                        collected.put(name, List.copyOf(items));
                    }
                };
            }

            @Override
            public void visitEnd() {
                sink.accept(new AnnotationValues(collected));
            }
        };
    }

    /** 注解里的枚举常量：保留声明类型描述符与常量名。 */
    record EnumValue(String descriptor, String constant) {}
}
