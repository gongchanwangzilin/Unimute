package dev.unimute.inject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 一个注解的元素集合，按元素名取值。
 *
 * <p>取值入口只回答"注解里有没有这个元素、值是什么"，不替调用方兜底：缺元素返回空 Optional，
 * 由解析器决定这是拒绝还是可省。{@link #names()} 按名字排序，保证遍历顺序与字节码里的写入顺序无关。
 */
record AnnotationElements(Map<String, AnnotationValue> elements) {

    AnnotationElements {
        elements = Collections.unmodifiableMap(new TreeMap<>(elements));
    }

    /** 全部元素名，升序。 */
    Set<String> names() {
        return new TreeSet<>(elements.keySet());
    }

    /** 元素的原始值（含 Sequence / Nested），用于区分形态。 */
    Optional<AnnotationValue> raw(String name) {
        return Optional.ofNullable(elements.get(name));
    }

    /** 单值文本元素；空串视为未声明。序列不在此列——那是 {@link #texts(String)}。 */
    Optional<String> text(String name) {
        return raw(name)
                .flatMap(AnnotationElements::textOf)
                .filter(value -> !value.isBlank());
    }

    /** 文本或枚举常量（{@code @At.value} 在部分 Mixin 版本里写成枚举）。 */
    Optional<String> atom(String name) {
        return raw(name).flatMap(AnnotationElements::atomOf);
    }

    /** 字符串数组元素，允许写成单值或数组；非文本元素不会被冒充成文本。 */
    List<String> texts(String name) {
        List<String> collected = new ArrayList<>();
        raw(name).ifPresent(value -> collectTexts(value, collected));
        return List.copyOf(collected);
    }

    /** 布尔元素（{@code cancellable}/{@code remap} 这类开关）。 */
    Optional<Boolean> flag(String name) {
        return raw(name).flatMap(value -> value instanceof AnnotationValue.Flag flag
                ? Optional.of(flag.value())
                : Optional.empty());
    }

    /** 整数元素。 */
    OptionalLong number(String name) {
        return raw(name).map(AnnotationElements::numberOf).orElseGet(OptionalLong::empty);
    }

    /** 浮点元素（{@code float}/{@code double}）。 */
    OptionalDouble real(String name) {
        Optional<AnnotationValue> value = raw(name);
        if (value.isPresent() && value.get() instanceof AnnotationValue.Real real) {
            return OptionalDouble.of(real.value());
        }
        return OptionalDouble.empty();
    }

    /**
     * 嵌套注解的<b>全部</b>实例：单个 {@code @X} 与数组 {@code @X[]} 是同一个语义。
     *
     * <p>{@link #nested(String)} 只认「单个」形态（数组里恰好一个也算），因为绝大多数注解元素只有一份；
     * {@code @ModifyConstant.constant} 是真正的数组元素，必须能把每一份都读出来，读漏一份就等于少一条
     * 判别式、少一处注入。
     */
    List<AnnotationElements> nestedAll(String name) {
        return raw(name).map(AnnotationElements::nestedValues).orElseGet(List::of);
    }

    /** 一个元素值里承载的全部嵌套注解；非嵌套形态是「零份」，不是「读失败」。 */
    private static List<AnnotationElements> nestedValues(AnnotationValue value) {
        if (value instanceof AnnotationValue.Nested nested) {
            return List.of(new AnnotationElements(nested.elements()));
        }
        if (value instanceof AnnotationValue.Sequence sequence) {
            return sequence.values().stream()
                    .filter(item -> item instanceof AnnotationValue.Nested)
                    .map(item -> new AnnotationElements(((AnnotationValue.Nested) item).elements()))
                    .toList();
        }
        return List.of();
    }

    /**
     * 元素在字节码里<b>存在</b>，但值是空数组（{@code constant = {}}）。
     *
     * <p>与元素根本没写是同一个语义：上游 {@code ModifyConstantInjectionInfo.readInjectionPoints()}
     * 只看读出来的 {@code @Constant} 列表是否为空，空数组与缺席都补一份 {@code @Constant(log = true)}。
     * 少认这一种形态的后果是这条注解一条计划都不产、台账上也不留码——「静默少做」。
     */
    boolean isEmptyArray(String name) {
        return raw(name)
                .map(value -> value instanceof AnnotationValue.Sequence sequence && sequence.values().isEmpty())
                .orElse(false);
    }

    /** 嵌套注解元素。 */
    Optional<AnnotationElements> nested(String name) {
        return raw(name).flatMap(AnnotationElements::nestedOf);
    }

    private static Optional<String> textOf(AnnotationValue value) {
        if (value instanceof AnnotationValue.Text text) {
            return Optional.of(text.value());
        }
        return Optional.empty();
    }

    private static Optional<String> atomOf(AnnotationValue value) {
        if (value instanceof AnnotationValue.Text text) {
            return Optional.of(text.value());
        }
        if (value instanceof AnnotationValue.Enumeration enumeration) {
            return Optional.of(enumeration.constant());
        }
        return Optional.empty();
    }

    private static OptionalLong numberOf(AnnotationValue value) {
        if (value instanceof AnnotationValue.Numeric number) {
            return OptionalLong.of(number.value());
        }
        return OptionalLong.empty();
    }

    /**
     * 取出嵌套注解的元素表。{@code slice = @Slice(...)} 这种单个嵌套注解在字节码里既可能直接是
     * {@code Nested}，也可能被收成"只含一个元素的 {@code Sequence}"；两种都是同一个语义，都要认。
     *
     * <p>曾经只认前一种，后果是 {@code @Slice} 被当成"没写 slice"，注入范围从一段悄悄放大到整个方法——
     * 那是最容易造成真实误伤的形态，所以这里两种形态都必须落到同一个结果上。
     */
    private static Optional<AnnotationElements> nestedOf(AnnotationValue value) {
        if (value instanceof AnnotationValue.Nested nested) {
            return Optional.of(new AnnotationElements(nested.elements()));
        }
        if (value instanceof AnnotationValue.Sequence sequence && sequence.values().size() == 1) {
            return nestedOf(sequence.values().get(0));
        }
        return Optional.empty();
    }

    private static void collectTexts(AnnotationValue value, List<String> sink) {
        if (value instanceof AnnotationValue.Text text) {
            sink.add(text.value());
        }
        if (value instanceof AnnotationValue.Enumeration enumeration) {
            sink.add(enumeration.constant());
        }
        if (value instanceof AnnotationValue.Sequence sequence) {
            for (AnnotationValue item : sequence.values()) {
                collectTexts(item, sink);
            }
        }
    }
}
