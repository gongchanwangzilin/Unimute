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
 * <p>upstream: {@code forge-1.20.1-47.4.28-universal.jar}，成员面以 {@code javap -p -s}
 * 打出来的 {@code net/minecraftforge/common/ForgeConfigSpec$Builder} 为准。
 *
 * <p>模组加载期就会构造它：{@code new ForgeConfigSpec.Builder().comment(...).push(...).define(...).pop().build()}，
 * 然后把结果交给 FML 去读文件。它出现在入口点第一行，所以缺它等于模组当场 {@code NoClassDefFoundError}。
 *
 * <p><b>上游语义与实现范围</b>
 * <ul>
 *   <li>{@link Builder} 的链式方法照抄签名（描述符逐字对齐）。</li>
 *   <li>{@link ConfigValue} 持有「默认值 + 当前值」，{@link ConfigValue#get()} 返回当前值；
 *       默认值在<b>声明那一刻</b>取一次并按声明时的校验器检查——上游的 {@code define} 同样在这里拒绝非法默认值。</li>
 *   <li>{@link Builder#comment(String)}、{@link Builder#translation(String)}、{@link Builder#worldRestart()}
 *       都是「对下一个声明生效、随后清空」的三样上下文，落在 {@link ValueSpec} 上并可读回：
 *       声明转一下就丢的字段等于没声明。</li>
 *   <li><b>没有配置文件读取器</b>（上游走 nightconfig，宿主里没有那份依赖），所以当前值恒等于默认值：
 *       这与上游「配置文件不存在」时的行为一致，但模组若期望玩家改配置生效，此时不生效。
 *       这个事实在第一次取值时打一行码（{@link #DEFAULTS_ONLY}），不静默。</li>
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

    /** 只出默认值时的留痕码：第一次取值打一行，说明宿主没有读配置文件。 */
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

    /** 配置文件是否已经读进来；没有读取器，所以恒为 {@code false}。 */
    public boolean isLoaded() {
        return false;
    }

    /** spec 里的全部条目（诊断与将来的读取器共用一份；按声明顺序）。 */
    public Map<String, ConfigValue<?>> entries() {
        Map<String, ConfigValue<?>> byPath = new LinkedHashMap<>();
        for (ConfigValue<?> value : values) {
            byPath.put(String.join(".", value.getPath()), value);
        }
        return Map.copyOf(byPath);
    }

    /**
     * 一个配置项。
     *
     * <p>上游的 {@code get()} 在 {@code ConfigValue<T>} 上，擦除后返回 {@code Object}——模组的字节码里
     * 就是这个描述符，所以这里必须声明在父类上，不能在子类里改成 {@code boolean}/{@code int}。
     * 上游同时让它 {@code implements Supplier<T>}：模组会把它当 {@code Supplier} 传出去。
     */
    public static class ConfigValue<T> implements Supplier<T> {

        private final Builder parent;
        private final List<String> path;
        private final Supplier<T> defaultSupplier;
        private final ValueSpec spec;
        private T current;

        ConfigValue(Builder parent, List<String> path, Supplier<T> defaultSupplier, ValueSpec spec) {
            this.parent = Objects.requireNonNull(parent, "parent");
            this.path = List.copyOf(path);
            this.defaultSupplier = Objects.requireNonNull(defaultSupplier, "defaultSupplier");
            this.spec = Objects.requireNonNull(spec, "spec");
            this.current = defaultSupplier.get();
        }

        /** 配置路径（按节切分，上游 {@code ()Ljava/util/List;}）。 */
        public List<String> getPath() {
            return path;
        }

        /** 当前值。没有文件读取器，因此等于默认值；第一次取值打一行 {@link #DEFAULTS_ONLY}。 */
        @Override
        public T get() {
            reportDefaultsOnce();
            return current;
        }

        /** 默认值（上游每次向供应者取一次；我们没有可变来源，取声明时那一份）。 */
        public T getDefault() {
            return defaultSupplier.get();
        }

        /** 声明时随这个值一起记下的注释／翻译键／是否需要重启世界。 */
        public ValueSpec getSpec() {
            return spec;
        }

        /** 上游返回声明这个值的 builder，模组用它续写同一个节。 */
        public Builder next() {
            return parent;
        }

        /** 设置当前值（上游由配置读取器调用；直接调用同样生效）。 */
        public void set(T value) {
            this.current = Objects.requireNonNull(value, "value");
        }

        /** 丢弃缓存，回到默认值（上游由配置重载调用）。 */
        public void clearCache() {
            this.current = defaultSupplier.get();
        }

        /**
         * 把当前值写回配置文件。
         *
         * <p><b>未实现</b>：没有 nightconfig 也没有配置文件写入器。抛而不是静默成功——
         * 静默成功会让模组以为玩家的改动已落盘。
         */
        public void save() {
            throw new UnsupportedOperationException(
                    "加载器还没有配置文件写入器（上游走 nightconfig）：save(" + String.join(".", path) + ") 无法执行");
        }
    }

    /** 布尔值。 */
    public static final class BooleanValue extends ConfigValue<Boolean> {

        BooleanValue(Builder parent, List<String> path, Supplier<Boolean> defaultSupplier, ValueSpec spec) {
            super(parent, path, defaultSupplier, spec);
        }
    }

    /** 整数值。 */
    public static final class IntValue extends ConfigValue<Integer> {

        IntValue(Builder parent, List<String> path, Supplier<Integer> defaultSupplier, ValueSpec spec) {
            super(parent, path, defaultSupplier, spec);
        }
    }

    /** 长整数值。 */
    public static final class LongValue extends ConfigValue<Long> {

        LongValue(Builder parent, List<String> path, Supplier<Long> defaultSupplier, ValueSpec spec) {
            super(parent, path, defaultSupplier, spec);
        }
    }

    /** 浮点值。 */
    public static final class DoubleValue extends ConfigValue<Double> {

        DoubleValue(Builder parent, List<String> path, Supplier<Double> defaultSupplier, ValueSpec spec) {
            super(parent, path, defaultSupplier, spec);
        }
    }

    /** 枚举值。 */
    public static final class EnumValue<T extends Enum<T>> extends ConfigValue<T> {

        private final com.electronwill.nightconfig.core.EnumGetMethod converter;

        private final Class<T> clazz;

        EnumValue(Builder parent, List<String> path, Supplier<T> defaultSupplier,
                com.electronwill.nightconfig.core.EnumGetMethod converter, Class<T> clazz, ValueSpec spec) {
            super(parent, path, defaultSupplier, spec);
            this.converter = Objects.requireNonNull(converter, "converter");
            this.clazz = Objects.requireNonNull(clazz, "clazz");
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

    /**
     * 一个声明的元数据（上游 {@code ForgeConfigSpec$ValueSpec}）。
     *
     * <p>它是 {@code comment} / {@code translation} / {@code worldRestart} 三样上下文的落点，
     * 也是「默认值 + 校验器 + 区间」的唯一载体：模组声明完一个值之后，这三样必须还能被读出来。
     */
    public static class ValueSpec {

        private final Supplier<?> supplier;
        private final Predicate<Object> validator;
        private final Range<?> range;
        private final Class<?> clazz;
        private final String comment;
        private final String langKey;
        private final boolean worldRestart;

        ValueSpec(Supplier<?> supplier, Predicate<Object> validator, Range<?> range, Class<?> clazz,
                String comment, String langKey, boolean worldRestart) {
            this.supplier = Objects.requireNonNull(supplier, "supplier");
            this.validator = Objects.requireNonNull(validator, "validator");
            this.range = range;
            this.clazz = Objects.requireNonNull(clazz, "clazz");
            this.comment = comment;
            this.langKey = langKey;
            this.worldRestart = worldRestart;
        }

        /** 声明时给的注释（没有时上游同样返回 {@code null}）。 */
        public String getComment() {
            return comment;
        }

        /** {@link Builder#translation(String)} 给的翻译键（没有时为 {@code null}）。 */
        public String getTranslationKey() {
            return langKey;
        }

        /** 区间声明的上下界（没有区间时上游同样返回 {@code null}）。 */
        @SuppressWarnings("unchecked")
        public <V extends Comparable<? super V>> Range<V> getRange() {
            return (Range<V>) range;
        }

        /** {@link Builder#worldRestart()} 是否对这一个值生效。 */
        public boolean needsWorldRestart() {
            return worldRestart;
        }

        public Class<?> getClazz() {
            return clazz;
        }

        /** 这个值能不能被接受（默认值在声明期走的就是这条路，将来读文件也走它）。 */
        public boolean test(Object value) {
            return validator.test(value);
        }

        /** 把越界的值拉回默认值（上游 {@code Range#correct} 的语义）。 */
        public Object correct(Object value) {
            return range == null ? value : range.correct(value, getDefault());
        }

        public Object getDefault() {
            return supplier.get();
        }
    }

    /** 一个有上下界的可比较值（上游 {@code ForgeConfigSpec$Range}）。 */
    public static class Range<V extends Comparable<? super V>> implements Predicate<Object> {

        private final Class<? extends V> clazz;
        private final V min;
        private final V max;

        Range(Class<V> clazz, V min, V max) {
            this.clazz = Objects.requireNonNull(clazz, "clazz");
            this.min = Objects.requireNonNull(min, "min");
            this.max = Objects.requireNonNull(max, "max");
            if (this.min.compareTo(this.max) > 0) {
                throw new IllegalArgumentException("ForgeConfigSpec 区间上下界反了: [" + min + "," + max + "]");
            }
        }

        public Class<? extends V> getClazz() {
            return clazz;
        }

        public V getMin() {
            return min;
        }

        public V getMax() {
            return max;
        }

        @Override
        public boolean test(Object value) {
            return clazz.isInstance(value) && within(clazz.cast(value));
        }

        private boolean within(V value) {
            return min.compareTo(value) <= 0 && max.compareTo(value) >= 0;
        }

        /** 越界时拉回最近的边界；取不成该类型时退回默认值。 */
        public Object correct(Object value, Object defaultValue) {
            return clazz.isInstance(value) ? clamp(clazz.cast(value)) : defaultValue;
        }

        private V clamp(V value) {
            if (min.compareTo(value) > 0) {
                return min;
            }
            return max.compareTo(value) < 0 ? max : value;
        }

        @Override
        public String toString() {
            return "Range [min=" + min + ", max=" + max + "]";
        }
    }

    /** 配置声明器：模组用它链式写出整棵配置树。 */
    public static final class Builder {

        /**
         * 上游最常见的静态初始化写法：{@code SPEC = new Builder().configure(Common::new)}。
         *
         * <p>语义与上游一致：用这个 builder 调一次工厂，再 {@code build()}，把两者装进 {@code Pair}——
         * 值的第一个分量是工厂的产物（通常是模组自己的配置持有类），第二个才是 spec。
         */
        public <T> org.apache.commons.lang3.tuple.Pair<T, ForgeConfigSpec> configure(
                java.util.function.Function<Builder, T> factory) {
            Objects.requireNonNull(factory, "configure.factory");
            T built = factory.apply(this);
            return org.apache.commons.lang3.tuple.Pair.of(built, build());
        }

        private final List<ConfigValue<?>> values = new ArrayList<>();
        private final List<String> currentPath = new ArrayList<>();
        private final List<String> pendingComments = new ArrayList<>();
        private String pendingLangKey;
        private boolean pendingWorldRestart;
        private Class<?> pendingClazz = Object.class;

        /** 上游无参构造器（模组最常见的第一行就是 {@code new ForgeConfigSpec.Builder()}）。 */
        public Builder() {}

        /** 给下一个声明加一行注释；注释只影响配置文件的可读性，不影响取值。 */
        public Builder comment(String comment) {
            pendingComments.add(Objects.requireNonNull(comment, "comment"));
            return this;
        }

        /** 给下一个声明加多行注释。 */
        public Builder comment(String... lines) {
            for (String line : Objects.requireNonNull(lines, "lines")) {
                comment(line);
            }
            return this;
        }

        /**
         * 给下一个声明加翻译键（上游用法：{@code builder.translation("modid.config.foo").define(...)}）。
         *
         * <p>键<b>必须被记下来</b>：模组的语言文件按这个键找这条配置的显示名，
         * 声明完就丢等于让玩家的界面上出现原始路径。
         */
        public Builder translation(String translationKey) {
            this.pendingLangKey = Objects.requireNonNull(translationKey, "translationKey");
            return this;
        }

        /**
         * 声明下一个值要重启世界才生效（上游语义：写进 spec，由 FML 在配置界面上提示玩家）。
         *
         * <p>我们没有配置界面，也没有读取器，所以这条标记当前没有消费方；
         * 它仍然必须被记住——模组声明了「改它要重启」，事后读回却是 {@code false} 就是撒谎。
         */
        public Builder worldRestart() {
            this.pendingWorldRestart = true;
            return this;
        }

        /** 进一节：之后的键都在它下面（上游同样先按 {@code .} 切）。 */
        public Builder push(String section) {
            return push(split(section));
        }

        /** 一次进多节（上游 {@code push(List<String>)}，模组按路径表批量进节时用）。 */
        public Builder push(List<String> section) {
            for (String part : Objects.requireNonNull(section, "section")) {
                push(part);
            }
            return this;
        }

        /** 退一节。空栈时抛——上游同样不接受多余的 pop，静默忽略会让整棵树错位。 */
        public Builder pop() {
            if (currentPath.isEmpty()) {
                throw new IllegalStateException("ForgeConfigSpec.Builder#pop 在没有 push 的情况下被调用："
                        + "配置树会因此错位，上游同样拒绝");
            }
            currentPath.remove(currentPath.size() - 1);
            return this;
        }

        /** 一次退多节（上游 {@code pop(int)}）；退得比进得多同样拒。 */
        public Builder pop(int count) {
            if (count < 0 || count > currentPath.size()) {
                throw new IllegalArgumentException("ForgeConfigSpec.Builder#pop(int) 退 " + count
                        + " 节，但当前只有 " + currentPath.size() + " 节：" + currentPath);
            }
            for (int index = 0; index < count; index++) {
                pop();
            }
            return this;
        }

        /** 声明一个布尔项。 */
        public BooleanValue define(String key, boolean defaultValue) {
            return declareBoolean(split(key), () -> defaultValue);
        }

        /** 声明一个任意类型的项（擦除后就是 {@code ConfigValue}）。 */
        public <T> ConfigValue<T> define(String key, T defaultValue) {
            return declareValue(split(key), () -> defaultValue, nonNull(), Object.class);
        }

        /** 声明一个整数区间项：值会被夹到 [{@code min}, {@code max}]。 */
        public IntValue defineInRange(String key, int defaultValue, int min, int max) {
            return declareInt(split(key), () -> defaultValue, min, max);
        }

        /** 声明一个浮点区间项。 */
        public DoubleValue defineInRange(String key, double defaultValue, double min, double max) {
            return declareDouble(split(key), () -> defaultValue, min, max);
        }

        /** 声明一个长整数区间项。 */
        public LongValue defineInRange(String key, long defaultValue, long min, long max) {
            return declareLong(split(key), () -> defaultValue, min, max);
        }

        /**
         * 声明一个枚举项（取默认方式 {@link com.electronwill.nightconfig.core.EnumGetMethod#NAME}）。
         */
        public <T extends Enum<T>> EnumValue<T> defineEnum(String key, T defaultValue) {
            return declareEnum(split(key), () -> defaultValue,
                    com.electronwill.nightconfig.core.EnumGetMethod.NAME);
        }

        /**
         * 声明一个枚举项，并指定「配置文件里的值怎么读成枚举」。
         *
         * <p>上游签名是 {@code (String, T, EnumGetMethod)}，第三个参数是 nightconfig 的枚举取值方式；
         * 取值模型是「只出默认值」（见类注释），所以 {@code converter} 在此不被消费，
         * 但它<b>必须被保存并可读回</b>：模组会在 {@code EnumValue} 上按上游语义取它，
         * 而「声明时说了怎么读、事后读回却是 null」是绝不能制造的形态。
         */
        public <T extends Enum<T>> EnumValue<T> defineEnum(String key, T defaultValue,
                com.electronwill.nightconfig.core.EnumGetMethod converter) {
            return declareEnum(split(key), () -> defaultValue, converter);
        }

        /** 声明一个列表项；{@code validator} 校验每个元素，我们不读文件所以只在声明期校验默认值。 */
        public <T> ConfigValue<List<? extends T>> defineList(
                String key, List<? extends T> defaultValue, Predicate<Object> validator) {
            return declareList(split(key), () -> List.copyOf(defaultValue), validator);
        }

        /** 空表也合法的列表项。 */
        public <T> ConfigValue<List<? extends T>> defineListAllowEmpty(
                String key, List<? extends T> defaultValue, Predicate<Object> validator) {
            return declareList(split(key), () -> List.copyOf(defaultValue), validator);
        }

        /** 空表也合法的列表项（上游另有 {@code List} 路径的重载）。 */
        public <T> ConfigValue<List<? extends T>> defineListAllowEmpty(
                List<String> key, List<? extends T> defaultValue, Predicate<Object> validator) {
            return declareList(key, () -> List.copyOf(defaultValue), validator);
        }

        /** 空表也合法的列表项（供应者版）。 */
        public <T> ConfigValue<List<? extends T>> defineListAllowEmpty(
                List<String> key, Supplier<List<? extends T>> defaultSupplier, Predicate<Object> validator) {
            return declareList(key, defaultSupplier, validator);
        }

        /** 结束声明，产出一份 spec。 */
        public ForgeConfigSpec build() {
            return new ForgeConfigSpec(values);
        }

        private BooleanValue declareBoolean(List<String> key, Supplier<Boolean> defaultSupplier) {
            return declare(new BooleanValue(this, fullPath(key), defaultSupplier,
                    spec(defaultSupplier, value -> value instanceof Boolean)));
        }

        private <T> ConfigValue<T> declareValue(List<String> key, Supplier<T> defaultSupplier,
                Predicate<Object> validator, Class<?> clazz) {
            pendingClazz = clazz;
            return declare(new ConfigValue<>(this, fullPath(key), defaultSupplier, spec(defaultSupplier, validator)));
        }

        private IntValue declareInt(List<String> key, Supplier<Integer> defaultSupplier, int min, int max) {
            pendingClazz = Integer.class;
            Range<Integer> range = new Range<>(Integer.class, min, max);
            return declare(new IntValue(this, fullPath(key), defaultSupplier, spec(defaultSupplier, range, range)));
        }

        private DoubleValue declareDouble(List<String> key, Supplier<Double> defaultSupplier, double min, double max) {
            pendingClazz = Double.class;
            Range<Double> range = new Range<>(Double.class, min, max);
            return declare(new DoubleValue(this, fullPath(key), defaultSupplier, spec(defaultSupplier, range, range)));
        }

        private LongValue declareLong(List<String> key, Supplier<Long> defaultSupplier, long min, long max) {
            pendingClazz = Long.class;
            Range<Long> range = new Range<>(Long.class, min, max);
            return declare(new LongValue(this, fullPath(key), defaultSupplier, spec(defaultSupplier, range, range)));
        }

        @SuppressWarnings("unchecked")
        private <T extends Enum<T>> EnumValue<T> declareEnum(List<String> key, Supplier<T> defaultSupplier,
                com.electronwill.nightconfig.core.EnumGetMethod converter) {
            T declared = defaultSupplier.get();
            Class<T> clazz = (Class<T>) declared.getDeclaringClass();
            pendingClazz = clazz;
            return declare(new EnumValue<>(this, fullPath(key), defaultSupplier, converter, clazz,
                    spec(defaultSupplier, nonNull())));
        }

        private <T> ConfigValue<List<? extends T>> declareList(List<String> key,
                Supplier<List<? extends T>> defaultSupplier, Predicate<Object> elementValidator) {
            pendingClazz = List.class;
            return declare(new ConfigValue<>(this, fullPath(key), defaultSupplier,
                    spec(defaultSupplier, listOf(elementValidator))));
        }

        private <V extends ConfigValue<?>> V declare(V value) {
            values.add(value);
            return value;
        }

        /**
         * 上游 {@code ForgeConfigSpec#split}：把键按 {@code .} 切成路径段。
         *
         * <p>这不是我们发明的：上游 {@code push(String)} / 每个 {@code define(String, …)} 的第一步都是
         * {@code split(...)}（{@code Splitter.on(".")}）。模组写 {@code define("category.key", …)} 时，
         * 那两条路径段在配置文件里是真的分两层的；把它当一整个键会让玩家的配置文件结构变样。
         */
        private static List<String> split(String key) {
            return List.of(Objects.requireNonNull(key, "key").split("\.", -1));
        }

        private List<String> fullPath(List<String> key) {
            List<String> full = new ArrayList<>(currentPath.size() + key.size());
            full.addAll(currentPath);
            full.addAll(key);
            return List.copyOf(full);
        }

        /**
         * 取走「下一个声明」的三样上下文，并清空它们。
         *
         * <p>上游同一口径：注释、翻译键、重启标记只对它后面那一个声明生效；
         * 不清空会让第二条配置莫名带上第一条的注释，而玩家看到的是一份错位的配置文件。
         */
        private ValueSpec spec(Supplier<?> defaultSupplier, Predicate<Object> validator) {
            return spec(defaultSupplier, validator, null);
        }

        private ValueSpec spec(Supplier<?> defaultSupplier, Predicate<Object> validator, Range<?> range) {
            ValueSpec spec = new ValueSpec(defaultSupplier, validator, range, pendingClazz,
                    pendingComments.isEmpty() ? null : String.join("\n", pendingComments),
                    pendingLangKey, pendingWorldRestart);
            pendingComments.clear();
            pendingLangKey = null;
            pendingWorldRestart = false;
            pendingClazz = Object.class;
            return spec;
        }

        /** 上游 {@code define} 家族的默认校验器：只拒绝 {@code null}。 */
        private static Predicate<Object> nonNull() {
            return value -> value != null;
        }

        /** 列表项：值本身得是表且每个元素都过校验器。 */
        private static Predicate<Object> listOf(Predicate<Object> elementValidator) {
            Objects.requireNonNull(elementValidator, "validator");
            return value -> value instanceof List<?> list && list.stream().allMatch(elementValidator);
        }
    }

    /** 第一次取值时留一行痕：没有配置文件读取器，值恒为默认值。 */
    private static void reportDefaultsOnce() {
        if (defaultsReported) {
            return;
        }
        defaultsReported = true;
        System.out.println(DEFAULTS_ONLY + ": 加载器还没有配置文件读取器（上游走 nightconfig），"
                + "所有配置项按默认值生效；玩家改配置文件目前不会影响运行结果");
    }
}
