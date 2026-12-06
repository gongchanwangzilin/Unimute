package com.electronwill.nightconfig.core;

import java.util.Optional;

/**
 * 枚举取值方式（按 night-config 3.6.4 的 {@code com.electronwill.nightconfig.core.EnumGetMethod} 实现）。
 *
 * <p><b>为什么我们提供这个类型</b>：模组的字节码里带着它的描述符
 * （例如 {@code ForgeConfigSpec$Builder#defineEnum(String, Enum, EnumGetMethod)}），
 * 我们要答这个话就必须有一个**可用的运行期类型**，否则模组一调就是 {@code NoClassDefFoundError}——
 * 那比「缺成员」更难查，因为堆栈指向模组自己的入口点。
 *
 * <p><b>语义照上游</b>：四个常量的两个自由度是「是否区分大小写」与「是否接受序号」：
 * {@link #NAME} 按名字精确匹配；{@link #NAME_IGNORECASE} 忽略大小写；
 * {@link #ORDINAL_OR_NAME} 值是数字则按序号、否则按名字精确匹配；{@link #ORDINAL_OR_NAME_IGNORECASE} 同上但忽略大小写。
 *
 * <p>两个方法的分工也照上游：{@link #get(Object, Class)} 取值失败时**抛**
 * {@link IllegalArgumentException}，{@link #validate(Object, Class)} 只回答能不能取。
 * 内部解析一律走 {@link Optional} 链——**不用 {@code if (x == null) return} 的空守卫，也不用
 * try/catch 把解析失败降级成默认值**：那两种形态在本仓由静态检查 SC002/SC003/SC004 直接拦下，
 * 而它们的共同后果都是「调用方看不出这里失败过」。
 */
public enum EnumGetMethod {

    NAME(true, false),

    NAME_IGNORECASE(false, false),

    ORDINAL_OR_NAME(true, true),

    ORDINAL_OR_NAME_IGNORECASE(false, true);

    private final boolean caseSensitive;

    private final boolean ordinalOk;

    EnumGetMethod(boolean caseSensitive, boolean ordinalOk) {
        this.caseSensitive = caseSensitive;
        this.ordinalOk = ordinalOk;
    }

    public boolean isCaseSensitive() {
        return this.caseSensitive;
    }

    public boolean isOrdinalOk() {
        return this.ordinalOk;
    }

    /**
     * 取枚举常量。
     *
     * @throws IllegalArgumentException 值既不是可接受的序号、也不是任何常量的名字
     */
    public <T extends Enum<T>> T get(Object value, Class<T> clazz) {
        return resolve(value, clazz).orElseThrow(() -> new IllegalArgumentException(
                "值 " + value + " 不是 " + clazz.getName() + " 的合法取值（方式 " + name() + "）"));
    }

    /**
     * 这个值能不能取成 {@code clazz} 的常量。
     */
    public <T extends Enum<T>> boolean validate(Object value, Class<T> clazz) {
        return resolve(value, clazz).isPresent();
    }

    private <T extends Enum<T>> Optional<T> resolve(Object value, Class<T> clazz) {
        if (value instanceof Enum<?> constant) {
            return clazz.isInstance(constant) ? Optional.of(clazz.cast(constant)) : Optional.empty();
        }
        return Optional.ofNullable(clazz.getEnumConstants()).flatMap(constants -> byOrdinal(value, constants)
                .or(() -> byName(value, constants)));
    }

    private <T extends Enum<T>> Optional<T> byOrdinal(Object value, T[] constants) {
        return this.ordinalOk
                ? asOrdinal(value, constants.length).map(ordinal -> constants[ordinal])
                : Optional.empty();
    }

    private <T extends Enum<T>> Optional<T> byName(Object value, T[] constants) {
        Optional<String> name = asText(value);
        return name.flatMap(text -> findByName(text, constants));
    }

    private <T extends Enum<T>> Optional<T> findByName(String text, T[] constants) {
        for (T constant : constants) {
            boolean matches = this.caseSensitive ? constant.name().equals(text) : constant.name().equalsIgnoreCase(text);
            if (matches) {
                return Optional.of(constant);
            }
        }
        return Optional.empty();
    }

    private static Optional<String> asText(Object value) {
        return value instanceof CharSequence sequence ? Optional.of(sequence.toString()) : Optional.empty();
    }

    private static Optional<Integer> asOrdinal(Object value, int bound) {
        Optional<Integer> candidate = value instanceof Number number
                ? Optional.of(number.intValue())
                : asText(value).flatMap(EnumGetMethod::parseOrdinal);
        return candidate.filter(ordinal -> ordinal >= 0 && ordinal < bound);
    }

    /**
     * 只把「全是数字且长度安全」的文本当序号；不做异常驱动的解析，
     * 因为那会让「这不是序号」这件事以 catch 的形式被静默吞掉。
     */
    private static Optional<Integer> parseOrdinal(String text) {
        boolean digitsOnly = !text.isEmpty() && text.length() <= 9
                && text.chars().allMatch(Character::isDigit);
        return digitsOnly ? Optional.of(Integer.valueOf(text)) : Optional.empty();
    }
}
