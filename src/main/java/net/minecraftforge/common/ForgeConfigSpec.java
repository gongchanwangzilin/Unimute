package net.minecraftforge.common;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * 配置声明（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.ForgeConfigSpec}）。
 *
 * <p>模组加载期就会构造它：{@code new ForgeConfigSpec.Builder().comment(...).push(...).define(...).pop().build()}，
 * 然后把结果交给 FML 去读文件。它出现在入口点第一行，所以缺它等于模组当场 {@code NoClassDefFoundError}。
 *
 * <p><b>上游语义与我们的实现范围</b>
 * <ul>
 *   <li>{@link Builder} 的链式方法全部照抄签名（描述符逐字对齐：{@code define(String,Object)} 擦除后是
 *       {@code ConfigValue}，{@code defineInRange} 三个重载擦除后分别是 Int/Double/Long 的值类型）。</li>
 *   <li>每个值持有「默认值 + 当前值」，{@link ConfigValue#get()} 返回当前值。</li>
 *   <li><b>我们还没有配置文件的读取器</b>（上游走 nightconfig，我们的宿主里没有那份依赖），
 *       所以当前值恒等于默认值：这与上游「配置文件不存在」时的行为一致，但模组若期望玩家改配置生效，
 *       此时不生效。这个事实在第一次取值时打一行码（{@link #DEFAULTS_ONLY}），不静默。</li>
 *   <li>{@link Builder#configure(java.util.function.Function)} 已按上游字节码实现：先
 *       {@code apply(this)}、再 {@code build()}、最后 {@code Pair.of(值, spec)}——顺序抄自上游
 *       {@code forge-1.20.1-47.4.28-universal.jar} 里该方法的字节码（{@code invokeinterface Function.apply}
 *       → {@code invokevirtual build} → {@code invokestatic Pair.of}）。返回类型是 commons-lang3 的
 *       {@code Pair}：那是运行期本来就有的真包，我们只借它的类型，不垫一份。</li>
 *   <li>{@code setConfig(CommentedConfig)} 需要 nightconfig 的类型，本类<b>不声明</b>它：调用会在链接期
 *       得到 {@code NoSuchMethodError}（明确），而不是拿到一个假的成功（隐蔽）。</li>
 * </ul>
 */
public final class ForgeConfigSpec {

    /** 只出默认值时的留痕码：第一次取值打一行，说明我们没有读配置文件。 */
    public static final String DEFAULTS_ONLY = "CONFIG_DEFAULTS_ONLY";

    private static boolean defaultsReported;

    private final List<ConfigValue<?>> values;

    private ForgeConfigSpec(List<ConfigValue<?>> values) {
        this.values = List.copyOf(values);
    }

    /** 本 spec 声明的条目数（诊断用；与 {@code values} 是同一份，不另数一遍）。 */
    public int size() {
        return values.size();
    }

    /** 配置文件是否已经读进来；我们没有读取器，所以恒为 {@code false}。 */
    public boolean isLoaded() {
        return false;
    }

    /**
     * 一个配置项。
     *
     * <p>上游的 {@code get()} 在 {@code ConfigValue<T>} 上，擦除后返回 {@code Object}——模组的字节码里
     * 就是这个描述符，所以这里必须声明在父类上，不能在子类里改成 {@code boolean}/{@code int}。
     */
    public static class ConfigValue<T> {

        private final String path;
        private final T defaultValue;
        private T current;

        ConfigValue(String path, T defaultValue) {
            this.path = path;
            this.defaultValue = defaultValue;
            this.current = defaultValue;
        }

        /** 配置路径（{@code section.sub.key}）。 */
        public String getPath() {
            return path;
        }

        /** 当前值。我们不做文件读取，因此等于默认值；第一次取值打一行 {@link #DEFAULTS_ONLY}。 */
        @SuppressWarnings("unchecked")
        public T get() {
            reportDefaultsOnce();
            return current;
        }

        /** 默认值。 */
        public T getDefault() {
            return defaultValue;
        }

        /** 设置当前值（上游由配置读取器调用；直接调用同样生效）。 */
        public void set(T value) {
            this.current = value;
        }

        /**
         * 把当前值写回配置文件。
         *
         * <p><b>未实现</b>：我们没有 nightconfig 也没有配置文件写入器。抛而不是静默成功——
         * 静默成功会让模组以为玩家的改动已落盘。
         */
        public void save() {
            throw new UnsupportedOperationException(
                    "本加载器还没有配置文件写入器（上游走 nightconfig）：save(" + path + ") 无法执行");
        }
    }

    /** 布尔值。 */
    public static final class BooleanValue extends ConfigValue<Boolean> {

        BooleanValue(String path, boolean defaultValue) {
            super(path, defaultValue);
        }
    }

    /** 整数值。 */
    public static final class IntValue extends ConfigValue<Integer> {

        IntValue(String path, int defaultValue) {
            super(path, defaultValue);
        }
    }

    /** 长整数值。 */
    public static final class LongValue extends ConfigValue<Long> {

        LongValue(String path, long defaultValue) {
            super(path, defaultValue);
        }
    }

    /** 浮点值。 */
    public static final class DoubleValue extends ConfigValue<Double> {

        DoubleValue(String path, double defaultValue) {
            super(path, defaultValue);
        }
    }

    /** 枚举值。 */
    public static final class EnumValue<T extends Enum<T>> extends ConfigValue<T> {

        private final com.electronwill.nightconfig.core.EnumGetMethod converter;

        private final Class<T> clazz;

        EnumValue(String path, T defaultValue, com.electronwill.nightconfig.core.EnumGetMethod converter,
                Class<T> clazz) {
            super(path, defaultValue);
            this.converter = converter;
            this.clazz = clazz;
        }

        /** 声明时指定的取值方式（上游同名成员 {@code converter} 的语义）。 */
        public com.electronwill.nightconfig.core.EnumGetMethod getConverter() {
            return this.converter;
        }

        /** 这个枚举项的类型。 */
        public Class<T> getClazz() {
            return this.clazz;
        }
    }

    /** 配置声明器：模组用它链式写出整棵配置树。 */
    public static final class Builder {

        /**
         * 上游最常见的静态初始化写法：{@code SPEC = new Builder().configure(Common::new)}。
         *
         * <p>语义与上游一致：用这个 builder 调一次工厂，再 {@code build()}，把两者装进 {@code Pair}——
         * 值的第一个分量是工厂的产物（通常是模组自己的配置持有类），第二个才是 spec。
         * <b>本类不读配置文件</b>，所以 spec 里的当前值恒为默认值（见类注释）。
         */
        public <T> org.apache.commons.lang3.tuple.Pair<T, ForgeConfigSpec> configure(
                java.util.function.Function<Builder, T> factory) {
            Objects.requireNonNull(factory, "configure.factory");
            T built = factory.apply(this);
            return org.apache.commons.lang3.tuple.Pair.of(built, build());
        }

        private final List<ConfigValue<?>> values = new ArrayList<>();
        private final List<String> path = new ArrayList<>();
        private final List<String> comments = new ArrayList<>();

        /** 上游无参构造器（模组最常见的第一行就是 {@code new ForgeConfigSpec.Builder()}）。 */
        public Builder() {}

        /** 给下一批 {@code define} 加一行注释；注释只影响配置文件的可读性，不影响取值。 */
        public Builder comment(String comment) {
            comments.add(Objects.requireNonNull(comment, "comment"));
            return this;
        }

        /** 给下一批 {@code define} 加多行注释。 */
        public Builder comment(String... lines) {
            for (String line : Objects.requireNonNull(lines, "lines")) {
                comment(line);
            }
            return this;
        }

        /** 进一节：之后的键都在它下面。 */
        public Builder push(String section) {
            path.add(Objects.requireNonNull(section, "section"));
            return this;
        }

        /** 退一节。空栈时抛——上游同样不接受多余的 pop，静默忽略会让整棵树错位。 */
        public Builder pop() {
            if (path.isEmpty()) {
                throw new IllegalStateException("ForgeConfigSpec.Builder#pop 在没有 push 的情况下被调用："
                        + "配置树会因此错位，上游同样拒绝");
            }
            path.remove(path.size() - 1);
            return this;
        }

        /** 声明一个布尔项。 */
        public BooleanValue define(String key, boolean defaultValue) {
            BooleanValue value = new BooleanValue(key(key), defaultValue);
            values.add(value);
            return value;
        }

        /** 声明一个任意类型的项（擦除后就是 {@code ConfigValue}）。 */
        public <T> ConfigValue<T> define(String key, T defaultValue) {
            ConfigValue<T> value = new ConfigValue<>(key(key), defaultValue);
            values.add(value);
            return value;
        }

        /** 声明一个整数区间项：值会被夹到 [{@code min}, {@code max}]。 */
        public IntValue defineInRange(String key, int defaultValue, int min, int max) {
            requireRange(min, max, key, defaultValue);
            IntValue value = new IntValue(key(key), clamp(defaultValue, min, max));
            values.add(value);
            return value;
        }

        /** 声明一个浮点区间项。 */
        public DoubleValue defineInRange(String key, double defaultValue, double min, double max) {
            if (!(min <= max)) {
                throw new IllegalArgumentException("ForgeConfigSpec 区间上下界反了: key=" + key + " [" + min + "," + max + "]");
            }
            double clamped = Math.min(Math.max(defaultValue, min), max);
            DoubleValue value = new DoubleValue(key(key), clamped);
            values.add(value);
            return value;
        }

        /** 声明一个长整数区间项。 */
        public LongValue defineInRange(String key, long defaultValue, long min, long max) {
            if (min > max) {
                throw new IllegalArgumentException("ForgeConfigSpec 区间上下界反了: key=" + key + " [" + min + "," + max + "]");
            }
            LongValue value = new LongValue(key(key), Math.min(Math.max(defaultValue, min), max));
            values.add(value);
            return value;
        }

        /**
         * 声明一个枚举项（取默认方式 {@link com.electronwill.nightconfig.core.EnumGetMethod#NAME}）。
         */
        public <T extends Enum<T>> EnumValue<T> defineEnum(String key, T defaultValue) {
            return defineEnum(key, defaultValue, com.electronwill.nightconfig.core.EnumGetMethod.NAME);
        }

        /**
         * 声明一个枚举项，并指定「配置文件里的值怎么读成枚举」。
         *
         * <p>上游签名是 {@code (String, T, EnumGetMethod)}，第三个参数是 nightconfig 的枚举取值方式；
         * 本类的取值模型是「只出默认值」（见类注释），所以 {@code converter} 在此不被消费，
         * 但它**必须被保存并可读回**：模组会在 {@code EnumValue} 上按上游语义取它，
         * 而「声明时说了怎么读、事后读回却是 null」是我们绝不能制造的形态。
         */
        @SuppressWarnings("unchecked")
        public <T extends Enum<T>> EnumValue<T> defineEnum(String key, T defaultValue,
                com.electronwill.nightconfig.core.EnumGetMethod converter) {
            Objects.requireNonNull(converter, "defineEnum.converter");
            EnumValue<T> value = new EnumValue<>(key(key), defaultValue, converter,
                    (Class<T>) defaultValue.getDeclaringClass());
            values.add(value);
            return value;
        }

        /** 声明一个列表项；{@code validator} 只在上游读取配置时用于校验，我们不读文件所以不调用它。 */
        @SuppressWarnings("unchecked")
        public <T> ConfigValue<List<? extends T>> defineList(
                String key, List<? extends T> defaultValue, Predicate<Object> validator) {
            Objects.requireNonNull(validator, "validator");
            ConfigValue<List<? extends T>> value = new ConfigValue<>(key(key), List.copyOf(defaultValue));
            values.add(value);
            return value;
        }

        /** 空表也合法的列表项（上游语义：允许声明成空列表）。 */
        @SuppressWarnings("unchecked")
        public <T> ConfigValue<List<? extends T>> defineListAllowEmpty(
                List<String> path2, Supplier<List<? extends T>> defaultSupplier, Predicate<Object> validator) {
            Objects.requireNonNull(defaultSupplier, "defaultSupplier");
            Objects.requireNonNull(validator, "validator");
            List<? extends T> defaultValue = defaultSupplier.get();
            return defineList(String.join(".", path2), defaultValue, validator);
        }

        /** 空表也合法的列表项（上游有两个重载：带默认表与带供应者；这里两个都提供）。 */
        @SuppressWarnings("unchecked")
        public <T> ConfigValue<List<? extends T>> defineListAllowEmpty(
                List<String> path2, List<? extends T> defaultValue, Predicate<Object> validator) {
            Objects.requireNonNull(defaultValue, "defaultValue");
            return defineList(String.join(".", path2), defaultValue, validator);
        }

        /** 结束声明，产出一份 spec。 */
        public ForgeConfigSpec build() {
            return new ForgeConfigSpec(values);
        }

        private String key(String key) {
            Objects.requireNonNull(key, "key");
            if (path.isEmpty()) {
                return key;
            }
            return String.join(".", path) + "." + key;
        }

        private static void requireRange(int min, int max, String key, int defaultValue) {
            if (min > max) {
                throw new IllegalArgumentException("ForgeConfigSpec 区间上下界反了: key=" + key + " [" + min + "," + max + "]");
            }
            if (defaultValue < min || defaultValue > max) {
                // 上游同样拒绝：默认值必须在区间内，否则玩家看到的默认配置本身就是非法的。
                throw new IllegalArgumentException("ForgeConfigSpec 默认值不在区间内: key=" + key
                        + " default=" + defaultValue + " range=[" + min + "," + max + "]");
            }
        }

        private static int clamp(int value, int min, int max) {
            return Math.min(Math.max(value, min), max);
        }
    }

    /** 第一次取值时留一行痕：我们不读配置文件，值恒为默认值。 */
    private static void reportDefaultsOnce() {
        if (defaultsReported) {
            return;
        }
        defaultsReported = true;
        System.out.println(DEFAULTS_ONLY + ": 本加载器还没有配置文件读取器（上游走 nightconfig），"
                + "所有配置项按默认值生效；玩家改配置文件目前不会影响运行结果");
    }

    /** spec 里的全部条目（诊断与将来的读取器共用一份；按声明顺序）。 */
    public Map<String, ConfigValue<?>> entries() {
        Map<String, ConfigValue<?>> byPath = new LinkedHashMap<>();
        for (ConfigValue<?> value : values) {
            byPath.put(value.getPath(), value);
        }
        return Map.copyOf(byPath);
    }
}
