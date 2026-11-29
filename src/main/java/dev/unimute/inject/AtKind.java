package dev.unimute.inject;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * {@code @At} 的注入点种类。
 *
 * <p>只登记本层能解释的那一部分（{@code JUMP}、{@code INVOKE_ASSIGN} 等仍没有对应取值）。未知取值不是
 * 猜测成 HEAD，而是由解析器判成 {@link InjectionRejectionCode#AT_KIND_UNKNOWN} 拒绝。
 *
 * <p>{@link #CONSTANT} 由 {@code @ModifyConstant} 与其 {@code @Constant} 判别式承担：注解本身没有
 * {@code at} 元素，注入点固定是 {@code CONSTANT}，具体匹配哪个常量写在 {@link ConstantMatch} 里。
 */
public enum AtKind {
    HEAD,
    RETURN,
    TAIL,
    INVOKE,
    FIELD,
    NEW,
    STORE,
    LOAD,
    /** 常量指令（{@code ICONST_*}/{@code LDC}/{@code INSTANCEOF} 等）；判别式见 {@link ConstantMatch}。 */
    CONSTANT;

    /** 必须携带 {@code target} 才能定位的注入点种类；其余种类出现 target 视为自相矛盾的声明。 */
    public static final Set<AtKind> TARGET_BEARING =
            Collections.unmodifiableSet(EnumSet.of(INVOKE, FIELD, NEW));

    private static final Map<String, AtKind> BY_NAME = index();

    private static Map<String, AtKind> index() {
        Map<String, AtKind> byName = new TreeMap<>();
        for (AtKind kind : values()) {
            byName.put(kind.name(), kind);
        }
        return Collections.unmodifiableMap(byName);
    }

    /**
     * 把注解里的字面量（Mixin 的 {@code @At.value} 是字符串）映射成枚举。
     *
     * @return 空 Optional 表示这不是本骨架认识的注入点种类
     */
    public static Optional<AtKind> byName(String literal) {
        return Optional.ofNullable(BY_NAME.get(literal.trim().toUpperCase(Locale.ROOT)));
    }
}
