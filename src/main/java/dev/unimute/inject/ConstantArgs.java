package dev.unimute.inject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.Set;
import java.util.TreeSet;

/**
 * {@code @At("CONSTANT")} 的判别式：{@code args = "intValue=16"} 这一类键值对。
 *
 * <p><b>与 {@link ConstantMatch} 不是同一个判据</b>，尽管读的是同一套元素名：
 *
 * <ul>
 *   <li>{@link ConstantMatch} 是 {@code @ModifyConstant} 的「按值/类型挑选常量并改写」——判别式<ability>
 *       可以缺席（缺席即按处理器返回类型匹配），{@code ordinal} 写在 {@code @Constant} 上；</li>
 *   <li>本类描述「这条注入点落在哪一种常量指令上」——判别式<b>必须恰好一个</b>，一个都没有是硬失败，
 *       {@code ordinal} 写在 {@code @At} 上。上游 {@code BeforeConstant(InjectionPointData)} 里
 *       {@code validateDiscriminator(..., "V", ...)} 传的返回类型是 {@code "V"}，
 *       所以「按类型匹配」这条路在 {@code @At} 上是<b>不可达</b>的：{@code count == 0} 时
 *       {@code matchByType} 留在 {@code "V"} 并直接抛
 *       {@code No constant discriminator could be parsed in @At("CONSTANT") args}
 *       （{@code BeforeConstant.java:190-194}）。</li>
 * </ul>
 *
 * <p>上游出处：{@code BeforeConstant.java:176-205}（{@code InjectionPointData} 构造），
 * 元素解析顺序 {@code nullValue}/{@code intValue}/{@code floatValue}/{@code longValue}/{@code doubleValue}/
 * {@code stringValue}/{@code classValue}，{@code expandZeroConditions} 在 {@code @At} 路径上
 * <b>缺省不展开</b>（{@code data.get("expandZeroConditions", "")} 是空串，
 * {@code contains(condition.name())} 全部为假）。
 *
 * @param kind  判别式种类，用 {@link ConstantMatch.Kind} 的同一套词表（不含 {@code BY_TYPE}）
 * @param value 值；{@link ConstantMatch.Kind#CLASS} 时是内部名，{@link ConstantMatch.Kind#NULL} 时是
 *              写出来的开关值（{@code nullValue=false} 在上游也算「写了判别式」）
 */
public record ConstantArgs(ConstantMatch.Kind kind, Optional<Object> value) {

    /** {@code @At.args} 里本层解释的键；其余键带码拒绝。 */
    public static final Set<String> ELEMENTS = Set.of(
            "nullValue", "intValue", "floatValue", "longValue", "doubleValue", "stringValue", "classValue",
            "expandZeroConditions", "log");

    /** 上游 {@code Condition} 枚举名的样子；出现任何一个都意味着「把隐式零比较当成常量」。 */
    private static final List<String> ZERO_CONDITIONS =
            List.of("less_than", "greater_than");

    public ConstantArgs {
        if (kind == ConstantMatch.Kind.BY_TYPE) {
            throw new IllegalArgumentException("常量注入点没有「按类型匹配」这一种判别式");
        }
    }

    /** 判别式读不出来的原因。每一种对应一种修复动作，所以不许压成一个「不支持」。 */
    public enum Reason {
        /** 一个判别式都没写：上游在这里是硬失败，不是「按类型匹配」。 */
        DISCRIMINATOR_MISSING,
        /** 写了不止一个：上游 {@code validateDiscriminator} 的 "Conflicting constant discriminators"。 */
        DISCRIMINATOR_CONFLICT,
        /** 写了但读不出它该有的类型。 */
        VALUE_UNREADABLE,
        /** {@code expandZeroConditions} 要求把比较指令当成隐式零常量，本层不实现。 */
        ZERO_CONDITION_UNSUPPORTED,
        /** {@code args} 里出现本层没解释的键。 */
        ELEMENT_UNKNOWN
    }

    /** 解析结果：要么是判别式，要么是原因（两者恰好一个）。 */
    public record Parse(Optional<ConstantArgs> args, Optional<Reason> reason, String detail) {

        public Parse {
            if (args.isPresent() == reason.isPresent()) {
                throw new IllegalArgumentException("Parse 必须恰好给出判别式或原因之一");
            }
        }

        static Parse success(ConstantArgs args) {
            return new Parse(Optional.of(args), Optional.empty(), "");
        }

        static Parse failure(Reason reason, String detail) {
            return new Parse(Optional.empty(), Optional.of(reason), detail);
        }

        public boolean failed() {
            return reason.isPresent();
        }
    }

    /**
     * 从 {@code @At} 的元素表里取 {@code args} 的键值对；没写就是空。
     *
     * <p>切法按上游 {@code InjectionPointData.parseArgs}：第一个 {@code =} 之前是键、之后是值，
     * 没有 {@code =} 的键值是空串。
     */
    static Optional<Map<String, String>> argsOf(AnnotationElements at) {
        return at.raw("args").map(ConstantArgs::pairsOf);
    }

    private static Map<String, String> pairsOf(AnnotationValue value) {
        Map<String, String> pairs = new TreeMap<>();
        collectPairs(value, pairs);
        return pairs;
    }

    private static void collectPairs(AnnotationValue value, Map<String, String> pairs) {
        if (value instanceof AnnotationValue.Sequence sequence) {
            for (AnnotationValue item : sequence.values()) {
                collectPairs(item, pairs);
            }
            return;
        }
        String text = value instanceof AnnotationValue.Text plain ? plain.value() : value.toString();
        int equals = text.indexOf('=');
        if (equals < 0) {
            pairs.put(text, "");
            return;
        }
        pairs.put(text.substring(0, equals), text.substring(equals + 1));
    }

    /**
     * 把 {@code @At.args} 的键值对读成判别式。
     *
     * <p>键值对已经在调用方按上游 {@code InjectionPointData.parseArgs} 的口径切开
     * （第一个 {@code =} 之前是键、之后是值；没有 {@code =} 的键值是空串）。
     */
    public static Parse parse(Map<String, String> pairs) {
        List<String> unknown = new ArrayList<>();
        for (String key : pairs.keySet()) {
            if (!ELEMENTS.contains(key)) {
                unknown.add(key);
            }
        }
        if (!unknown.isEmpty()) {
            return Parse.failure(Reason.ELEMENT_UNKNOWN,
                    "args 里出现了本层没解释的键 " + unknown + "；@At(\"CONSTANT\") 只读 "
                            + new ArrayList<>(new TreeSet<>(ELEMENTS)));
        }
        String zeroConditions = pairs.getOrDefault("expandZeroConditions", "");
        if (mentionsZeroCondition(zeroConditions)) {
            return Parse.failure(Reason.ZERO_CONDITION_UNSUPPORTED,
                    "args 写了 expandZeroConditions=\"" + zeroConditions + "\"：它把 x<0 这类隐式零比较当成常量"
                            + "指令来匹配，本层只认显式常量指令；忽略它会让这条注入落在错误位置");
        }
        List<ConstantMatch.Kind> present = new ArrayList<>();
        List<ConstantArgs> parsed = new ArrayList<>();
        Map<String, String> unreadable = new LinkedHashMap<>();
        // 读取顺序与上游 BeforeConstant(InjectionPointData) 一致，冲突时贴出来的名字也就一致。
        readNull(pairs, present, parsed);
        readNumber(pairs, present, parsed, unreadable, "intValue", ConstantMatch.Kind.INT);
        readNumber(pairs, present, parsed, unreadable, "longValue", ConstantMatch.Kind.LONG);
        readNumber(pairs, present, parsed, unreadable, "floatValue", ConstantMatch.Kind.FLOAT);
        readNumber(pairs, present, parsed, unreadable, "doubleValue", ConstantMatch.Kind.DOUBLE);
        readText(pairs, present, parsed, "stringValue", ConstantMatch.Kind.STRING);
        readText(pairs, present, parsed, "classValue", ConstantMatch.Kind.CLASS);
        if (present.size() > 1) {
            return Parse.failure(Reason.DISCRIMINATOR_CONFLICT,
                    "args 同时写了多个判别式 " + present + "；上游 BeforeConstant.validateDiscriminator 对此是硬失败"
                            + "（Conflicting constant discriminators），本层不替你挑一个");
        }
        if (!unreadable.isEmpty()) {
            return Parse.failure(Reason.VALUE_UNREADABLE,
                    "args 里的判别式读不出它该有的类型：" + unreadable);
        }
        if (parsed.isEmpty()) {
            return Parse.failure(Reason.DISCRIMINATOR_MISSING,
                    "args 里一个常量判别式都没有：@At(\"CONSTANT\") 必须指明落在哪一种常量上"
                            + "（上游在这里抛 No constant discriminator could be parsed in @At(\"CONSTANT\") args），"
                            + "不像 @Constant 那样可以按方法返回类型匹配");
        }
        return Parse.success(parsed.get(0));
    }

    /**
     * 实参族的 {@code args} 是注解里的字符串数组原文，切法与 {@link #pairsOf} 一致。
     */
    public static Parse parse(List<String> rawArgs) {
        Map<String, String> pairs = new TreeMap<>();
        for (String raw : rawArgs) {
            int equals = raw.indexOf('=');
            if (equals < 0) {
                pairs.put(raw, "");
                continue;
            }
            pairs.put(raw.substring(0, equals), raw.substring(equals + 1));
        }
        return parse(pairs);
    }

    private static void readNull(Map<String, String> pairs, List<ConstantMatch.Kind> present,
            List<ConstantArgs> parsed) {
        // 上游 count(empty, ...) 只看「写没写」，nullValue=false 也算一条判别式（只是永远匹配不到）。
        Optional.ofNullable(pairs.get("nullValue")).ifPresent(text -> {
            present.add(ConstantMatch.Kind.NULL);
            parsed.add(new ConstantArgs(ConstantMatch.Kind.NULL, Optional.of(Boolean.parseBoolean(text))));
        });
    }

    private static void readNumber(Map<String, String> pairs, List<ConstantMatch.Kind> present,
            List<ConstantArgs> parsed, Map<String, String> unreadable, String element,
            ConstantMatch.Kind kind) {
        Optional.ofNullable(pairs.get(element)).ifPresent(text -> {
            present.add(kind);
            Optional<Object> value = switch (kind) {
                case INT -> numberOf(text, element, unreadable).map(found -> (Object) (int) (long) found);
                case LONG -> numberOf(text, element, unreadable).map(found -> (Object) found);
                case FLOAT -> floatOf(text, element, unreadable).map(found -> (Object) found);
                case DOUBLE -> doubleOf(text, element, unreadable).map(found -> (Object) found);
                default -> throw new IllegalStateException("readNumber 不接受判别式种类 " + kind);
            };
            if (value.isEmpty()) {
                unreadable.putIfAbsent(element, text);
                return;
            }
            parsed.add(new ConstantArgs(kind, value));
        });
    }

    private static void readText(Map<String, String> pairs, List<ConstantMatch.Kind> present,
            List<ConstantArgs> parsed, String element, ConstantMatch.Kind kind) {
        Optional.ofNullable(pairs.get(element)).ifPresent(text -> {
            present.add(kind);
            String value = kind == ConstantMatch.Kind.CLASS ? internalName(text) : text;
            parsed.add(new ConstantArgs(kind, Optional.of(value)));
        });
    }

    /** 类字面量的三种写法（点分 / 内部名 / 描述符）落到同一个内部名上。 */
    private static String internalName(String text) {
        if (text.startsWith("L") && text.endsWith(";")) {
            return text.substring(1, text.length() - 1);
        }
        return text.replace('.', '/');
    }

    private static boolean mentionsZeroCondition(String text) {
        String lowered = text.toLowerCase(Locale.ROOT);
        for (String condition : ZERO_CONDITIONS) {
            if (lowered.contains(condition)) {
                return true;
            }
        }
        return false;
    }

    private static Optional<Long> numberOf(String text, String element, Map<String, String> unreadable) {
        String trimmed = text.trim();
        boolean hex = trimmed.matches("(0[xX]|#)[0-9a-fA-F]+");
        if (!hex && !trimmed.matches("-?[0-9]+")) {
            unreadable.putIfAbsent(element, "原文 " + text + " 不是整数常量（既不是十进制也不是 0x/# 开头）");
            return Optional.empty();
        }
        String digits = hex ? trimmed.replaceFirst("^(0[xX]|#)", "") : trimmed;
        if (digits.length() > (hex ? 15 : 18)) {
            unreadable.putIfAbsent(element, "原文 " + text + " 超出 long 可表示范围，按读不懂记");
            return Optional.empty();
        }
        return Optional.of(hex ? Long.parseLong(digits, 16) : Long.parseLong(digits));
    }

    private static Optional<Float> floatOf(String text, String element, Map<String, String> unreadable) {
        String trimmed = text.trim();
        if (!trimmed.matches("[-+]?(NaN|Infinity|[0-9]*\\.[0-9]+|[0-9]+)([eE][-+]?[0-9]+)?[fFdD]?")) {
            unreadable.putIfAbsent(element, "原文 " + text + " 不是 float 常量");
            return Optional.empty();
        }
        return Optional.of(Float.parseFloat(trimmed));
    }

    private static Optional<Double> doubleOf(String text, String element, Map<String, String> unreadable) {
        String trimmed = text.trim();
        if (!trimmed.matches("[-+]?(NaN|Infinity|[0-9]*\\.[0-9]+|[0-9]+)([eE][-+]?[0-9]+)?[fFdD]?")) {
            unreadable.putIfAbsent(element, "原文 " + text + " 不是 double 常量");
            return Optional.empty();
        }
        return Optional.of(Double.parseDouble(trimmed));
    }

    /** 这条常量指令是不是判别式要的那一条；判据顺序与 {@code BeforeConstant.matchesConstantInsn} 一致。 */
    public boolean matches(ConstantValue constant) {
        if (kind != constant.kind()) {
            return false;
        }
        if (kind == ConstantMatch.Kind.NULL) {
            return Boolean.TRUE.equals(value.orElse(null));
        }
        return constant.value().filter(found -> found.equals(value.orElse(null))).isPresent();
    }

    /** 确定性文本，用于台账与排序键。 */
    public String describe() {
        return kind + value.map(found -> "=" + found).orElse("");
    }
}
