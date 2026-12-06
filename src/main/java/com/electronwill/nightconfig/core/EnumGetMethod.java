package com.electronwill.nightconfig.core;

/**
 * 枚举取值方式（按 night-config 3.6.4 的 {@code com.electronwill.nightconfig.core.EnumGetMethod} 实现）。
 *
 * <p><b>为什么我们提供这个类型</b>：模组的字节码里带着它的描述符
 * （例如 {@code ForgeConfigSpec$Builder#defineEnum(String, Enum, EnumGetMethod)}），
 * 我们自己要答这个话就必须有一个**可用的运行期类型**，否则模组一调就是 {@code NoClassDefFoundError}——
 * 那比「缺成员」更难查，因为堆栈指向模组自己的入口点。
 *
 * <p><b>语义照上游</b>：四个常量的两个自由度是「是否区分大小写」与「是否接受序号」。
 * <ul>
 *   <li>{@link #NAME}：按 {@code name()} 精确匹配；</li>
 *   <li>{@link #NAME_IGNORECASE}：按名字忽略大小写；</li>
 *   <li>{@link #ORDINAL_OR_NAME}：值是数字则按序号，否则按名字精确匹配；</li>
 *   <li>{@link #ORDINAL_OR_NAME_IGNORECASE}：同上，名字忽略大小写。</li>
 * </ul>
 *
 * <p>两个方法的分工也照上游：{@link #get(Object, Class)} 取值失败时**抛**
 * {@link IllegalArgumentException}，{@link #validate(Object, Class)} 只回答能不能取。
 * 「静默返回 null」在这里是不允许的形态——调用方会把它当成「配置里没有这一项」。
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
        T resolved = resolve(value, clazz);
        if (resolved == null) {
            throw new IllegalArgumentException("值 " + value + " 不是 " + clazz.getName() + " 的合法取值（方式 "
                    + name() + "）");
        }
        return resolved;
    }

    /**
     * 这个值能不能取成 {@code clazz} 的常量。
     */
    public <T extends Enum<T>> boolean validate(Object value, Class<T> clazz) {
        return resolve(value, clazz) != null;
    }

    private <T extends Enum<T>> T resolve(Object value, Class<T> clazz) {
        if (value == null) {
            return null;
        }
        if (value instanceof Enum<?> constant) {
            return clazz.isInstance(constant) ? clazz.cast(constant) : null;
        }
        T[] constants = clazz.getEnumConstants();
        if (constants == null) {
            return null;
        }
        if (this.ordinalOk) {
            Integer ordinal = asOrdinal(value, constants.length);
            if (ordinal != null) {
                return constants[ordinal];
            }
        }
        String name = value.toString();
        for (T constant : constants) {
            if (this.caseSensitive ? constant.name().equals(name) : constant.name().equalsIgnoreCase(name)) {
                return constant;
            }
        }
        return null;
    }

    private static Integer asOrdinal(Object value, int bound) {
        int ordinal;
        if (value instanceof Number number) {
            ordinal = number.intValue();
        } else if (value instanceof CharSequence text) {
            try {
                ordinal = Integer.parseInt(text.toString());
            } catch (NumberFormatException notANumber) {
                return null;
            }
        } else {
            return null;
        }
        return ordinal >= 0 && ordinal < bound ? ordinal : null;
    }
}
