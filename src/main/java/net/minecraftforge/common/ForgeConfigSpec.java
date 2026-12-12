package net.minecraftforge.common;

import com.electronwill.nightconfig.core.Config;
import com.electronwill.nightconfig.core.EnumGetMethod;
import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.electronwill.nightconfig.core.utils.UnmodifiableConfigWrapper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 配置声明（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.ForgeConfigSpec}）。
 *
 * <p>upstream: {@code forge-1.20.1-47.4.28-universal.jar}，
 * {@code javap -p -s 'net/minecraftforge/common/ForgeConfigSpec$Builder'} 的成员面逐条对照。
 *
 * <p>模组加载期就会构造它：{@code new ForgeConfigSpec.Builder().comment(...).push(...).define(...).pop().build()}，
 * 然后把结果交给 FML 去读文件。它出现在入口点第一行，所以缺一条成员等于模组当场 {@code NoSuchMethodError}。
 *
 * <p><b>上游语义与实现范围</b>
 * <ul>
 *   <li>{@link Builder} 的成员面按上游字节码逐条对齐：{@code define} 12 条、{@code defineInRange} 16 条、
 *       {@code defineEnum} 20 条、{@code defineInList} 4 条、{@code defineList} 4 条、
 *       {@code defineListAllowEmpty} 4 条，以及 {@code comment}/{@code translation}/{@code worldRestart}/
 *       {@code push}/{@code pop} 各形态。</li>
 *   <li>20 条 {@code defineEnum} 全部归到同一份数据上：{@code 路径 + 默认值 + EnumGetMethod + 枚举类型 + 白名单}。
 *       重载只决定这五样怎么来，不各存一套（布尔重载与最终形态的对应关系见各方法注释）。</li>
 *   <li>默认值按上游行为处理：<b>声明期不校验</b>（上游 {@code define(List, ValueSpec, Supplier)} 的字节码里
 *       没有校验调用），配置文件读进来时由 {@code Range#correct} 拉回边界。提前拒绝会把上游能加载的模组判死。</li>
 *   <li>{@code comment}/{@code translation}/{@code worldRestart} 只对下一个声明生效，落在 {@link ValueSpec} 上并可读回。</li>
 *   <li><b>没有配置文件读取器</b>（上游走 nightconfig，宿主里没有那份依赖），所以当前值恒等于默认值：
 *       这与上游「配置文件不存在」时的行为一致。这个事实在第一次取值时打一行码（{@link #DEFAULTS_ONLY}），不静默。</li>
 *   <li>{@code setConfig(CommentedConfig)} 需要 nightconfig 的类型，本类<b>不声明</b>它：调用在链接期得到
 *       {@code NoSuchMethodError}（明确），而不是拿到一个假的成功（隐蔽）。</li>
 * </ul>
 *
 * <p><b>继承关系照上游</b>：上游是 {@code ForgeConfigSpec extends UnmodifiableConfigWrapper<UnmodifiableConfig>}，
 * 所以 {@code getRaw(String)} / {@code getRaw(List)} / {@code valueMap()} / {@code entrySet()} / {@code contains(...)}
 * 全部是<b>从父类继承</b>的，本类一个都不另写（两份语义读者分不清哪个是真的）。父类要的那份容器由
 * {@code Builder#build()} 按路径写入每个声明的默认值造出来，落在上游同名字段 {@code values} 上。
 *
 * <p><b>关于 {@code config} 这个字段名</b>：47.4.28 的上游字节里没有叫 {@code config} 的字段
 * （字段表是 {@code levelComments} / {@code levelTranslationKeys} / {@code values} / {@code childConfig} /
 * {@code isCorrecting} 加五个 {@code static}），也不可能有——它全部是 {@code private}。所以「模组引用
 * {@code ForgeConfigSpec.config}」这件事在 47.4.28 上不成立，不能照着这个名字补一个字段：补出来的字段没有人会读到，
 * 只会让「矩阵里 absent 变 shim」而实际什么都没修好。
 */
public final class ForgeConfigSpec extends UnmodifiableConfigWrapper<UnmodifiableConfig> {

    /** 只出默认值时的留痕码：第一次取值打一行，说明宿主没有读配置文件。 */
    public static final String DEFAULTS_ONLY = "CONFIG_DEFAULTS_ONLY";

    /** 多行注释之间用什么连接（上游 {@code LINE_JOINER} 就是 {@code Joiner.on("\n")}）。 */
    private static final String LINE_SEPARATOR = "\n";

    private static boolean defaultsReported;

    /**
     * 上游同名字段（{@code private final UnmodifiableConfig values}）：本 spec 自己那份值容器。
     *
     * <p>上游有两个容器——{@code values}（默认值）与构造时传进来的那份 spec。这里只有一份，两个名字指同一个对象：
     * 没有配置文件读取器，默认值容器同时就是规格容器。
     */
    private final UnmodifiableConfig values;

    /** 按声明顺序排的条目表（诊断与将来的读取器共用；上游没有这个字段，它是本实现的登记表）。 */
    private final List<ConfigValue<?>> declared;

    private ForgeConfigSpec(List<ConfigValue<?>> declared, UnmodifiableConfig values) {
        super(values);
        this.values = values;
        this.declared = List.copyOf(declared);
    }

    /**
     * 上游 {@code ForgeConfigSpec#split}：把键按 {@code .} 切成路径段（上游用 {@code Splitter.on(".")}）。
     *
     * <p>模组写 {@code define("category.key", …)} 时，那两段在配置文件里是真的分两层的；
     * 当成一整个键会让玩家的配置文件结构变样，读写两端就永远对不上。
     */
    private static List<String> split(String key) {
        return List.of(Objects.requireNonNull(key, "key").split("\\.", -1));
    }

    /**
     * 本 spec 声明的条目数——**不再自己数一遍**：上游 {@code size()} 继承自
     * {@code UnmodifiableConfigWrapper}，答的是「那份值容器里有多少个键」。
     * 每个声明都按自己的路径写进了容器，两者在正常用法下相等；路径重复时以上游的答案为准。
     */
    public int size() {
        return super.size();
    }

    /**
     * 本 spec 自己的那份值容器（上游 {@code getSpec()}，返回 {@code values} 字段）。
     *
     * <p>模组用它做「这个键在规格里吗」「默认值是什么」——这两问现在都答得出来，因为
     * {@link #buildValues} 在构建时把每个声明的默认值按路径写进了这份 nightconfig 容器。
     */
    public UnmodifiableConfig getSpec() {
        return values;
    }

    /**
     * 是否正在做区间修正（上游 {@code isCorrecting()}）。
     *
     * <p>上游只在 {@code correct(CommentedConfig)} 执行期间为真；我们没有修正流程，所以恒为 {@code false}——
     * 这与上游「没有配置文件读进来」时的取值一致，不是编出来的常量。
     */
    public boolean isCorrecting() {
        return false;
    }

    /** 配置文件是否已经读进来；没有读取器，所以恒为 {@code false}。 */
    public boolean isLoaded() {
        return false;
    }

    /**
     * 把整份配置写回文件（上游 {@code ()V}，语料里 3 处引用）。
     *
     * <p><b>未实现</b>：没有 nightconfig 也没有配置文件写入器。抛而不是静默成功——
     * 静默成功会让模组以为玩家的改动已落盘，而下次启动原样读回旧值。
     */
    public void save() {
        throw new UnsupportedOperationException(
                "加载器还没有配置文件写入器（上游走 nightconfig）：ForgeConfigSpec#save() 无法执行");
    }

    /** spec 里的全部条目（诊断与将来的读取器共用一份；按声明顺序）。 */
    public Map<String, ConfigValue<?>> entries() {
        Map<String, ConfigValue<?>> byPath = new LinkedHashMap<>();
        for (ConfigValue<?> value : declared) {
            byPath.put(String.join(".", value.getPath()), value);
        }
        return Map.copyOf(byPath);
    }

    /**
     * 一个配置项。
     *
     * <p>上游的 {@code get()} 在 {@code ConfigValue<T>} 上，擦除后返回 {@code Object}——模组的字节码里
     * 就是这个描述符，所以必须声明在父类上，不能在子类里改成 {@code boolean}/{@code int}。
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

        /**
         * 当前值。
         *
         * <p>上游在 {@code childConfig == null}（配置未读入）时直接 {@code defaultSupplier.get()}——
         * 不做区间修正也不做白名单校验。我们同一口径：没有读取器，返回值就是声明时的默认值。
         */
        @Override
        public T get() {
            reportDefaultsOnce();
            return current;
        }

        /** 默认值（上游每次向供应者取一次；我们没有可变来源，取声明时那一份的语义等价物）。 */
        public T getDefault() {
            return defaultSupplier.get();
        }

        /** 声明时随这个值一起记下的注释／翻译键／重启标记／区间。 */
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

    /**
     * 枚举值。
     *
     * <p>上游 {@code EnumValue} 只存 {@code converter} 与 {@code clazz}——白名单（{@code Enum[]}/{@code Collection}
     * 重载）在上游被折进校验器里，事后问不出来。这里把白名单**同时作为数据存下来**：
     * 模组声明了允许哪些值，读回时就必须答得出哪些值。
     */
    public static final class EnumValue<T extends Enum<T>> extends ConfigValue<T> {

        private final EnumGetMethod converter;
        private final Class<T> clazz;
        private final List<T> allowedValues;
        private final boolean whitelistDeclared;

        EnumValue(Builder parent, List<String> path, Supplier<T> defaultSupplier, EnumGetMethod converter,
                Class<T> clazz, List<T> allowedValues, boolean whitelistDeclared, ValueSpec spec) {
            super(parent, path, defaultSupplier, spec);
            this.converter = Objects.requireNonNull(converter, "converter");
            this.clazz = Objects.requireNonNull(clazz, "clazz");
            this.allowedValues = List.copyOf(allowedValues);
            this.whitelistDeclared = whitelistDeclared;
        }

        /** 声明时指定的取值方式（上游同名成员 {@code converter} 的语义）。 */
        public EnumGetMethod getConverter() {
            return this.converter;
        }

        /** 这个枚举项的类型。 */
        public Class<T> getClazz() {
            return this.clazz;
        }

        /**
         * 声明时允许的取值，按声明顺序。
         *
         * <p>用「整表」重载（含二参 {@code defineEnum}）时这里是该枚举的全部常量——上游就是先把
         * {@code getEnumConstants()} 当成白名单传下去的。用谓词重载时这里是空表，见 {@link #hasAllowedValues()}。
         */
        public List<T> getAllowedValues() {
            return allowedValues;
        }

        /**
         * 声明时有没有给出白名单。
         *
         * <p>必须与 {@link #getAllowedValues()} 一起看：空表 + {@code false} 是「没声明白名单」，
         * 空表 + {@code true} 是「声明了一个空白名单」，后者与上游一样什么都收不下。
         */
        public boolean hasAllowedValues() {
            return whitelistDeclared;
        }

        /**
         * 把配置里的原始值按声明的方式读成枚举。
         *
         * @throws IllegalArgumentException 取值方式认不出这个值，或解析出来不在白名单／校验器允许的范围内
         */
        public T resolve(Object rawValue) {
            T resolved = this.converter.get(rawValue, this.clazz);
            if (!getSpec().test(resolved)) {
                throw new IllegalArgumentException("值 " + rawValue + " 不在 " + this.clazz.getName()
                        + " 允许的取值内: " + String.join(".", getPath()));
            }
            return resolved;
        }

        /** 设置当前值；越出白名单／校验器的值当场拒，不留到运行期。 */
        @Override
        public void set(T value) {
            super.set(resolve(value));
        }
    }

    /**
     * 一个声明的元数据（上游 {@code ForgeConfigSpec$ValueSpec}）。
     *
     * <p>它是 {@code comment} / {@code translation} / {@code worldRestart} 三样上下文的落点，
     * 也是「默认值 + 校验器 + 区间」的唯一载体：模组声明完一个值之后，这几样必须还能被读出来。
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

        /** {@code Builder#translation(String)} 给的翻译键（没有时为 {@code null}）。 */
        public String getTranslationKey() {
            return langKey;
        }

        /** 区间声明的上下界（没有区间时上游同样返回 {@code null}）。 */
        @SuppressWarnings("unchecked")
        public <V extends Comparable<? super V>> Range<V> getRange() {
            return (Range<V>) range;
        }

        /** {@code Builder#worldRestart()} 是否对这一个值生效。 */
        public boolean needsWorldRestart() {
            return worldRestart;
        }

        public Class<?> getClazz() {
            return clazz;
        }

        /** 这个值能不能被接受（{@link EnumValue#resolve} 走的就是这条路）。 */
        public boolean test(Object value) {
            return validator.test(value);
        }

        /** 把越界的值拉回边界（上游 {@code Range#correct} 的语义，配置文件读入时用）。 */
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
                Function<Builder, T> factory) {
            Objects.requireNonNull(factory, "configure.factory");
            T built = factory.apply(this);
            return org.apache.commons.lang3.tuple.Pair.of(built, build());
        }

        private final List<ConfigValue<?>> values = new ArrayList<>();
        private final List<String> currentPath = new ArrayList<>();
        private final List<String> pendingComments = new ArrayList<>();
        private String pendingLangKey;
        private boolean pendingWorldRestart;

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
         * <p>我们没有配置界面，所以这条标记当前没有读者；它仍然必须被记住——
         * 模组声明了「改它要重启」，事后读回却是 {@code false} 就是撒谎。
         */
        public Builder worldRestart() {
            this.pendingWorldRestart = true;
            return this;
        }

        /** 进一节：之后的键都在它下面（上游同样先按 {@code .} 切）。 */
        public Builder push(String section) {
            return push(split(section));
        }

        /** 一次进多节（上游 {@code push(List)}）。 */
        public Builder push(List<String> section) {
            currentPath.addAll(Objects.requireNonNull(section, "section"));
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

        // ---------------------------------------------------------------- define

        /** 布尔项（模组最常用的一条：语料里 26 次引用）。 */
        public BooleanValue define(String key, boolean defaultValue) {
            return declareBoolean(split(key), () -> defaultValue);
        }

        /** 布尔项（路径表形态）。 */
        public BooleanValue define(List<String> key, boolean defaultValue) {
            return declareBoolean(key, () -> defaultValue);
        }

        /** 布尔项（供应者形态：默认值在声明时才取）。 */
        public BooleanValue define(String key, Supplier<Boolean> defaultSupplier) {
            return declareBoolean(split(key), defaultSupplier);
        }

        /** 布尔项（供应者 + 路径表）。 */
        public BooleanValue define(List<String> key, Supplier<Boolean> defaultSupplier) {
            return declareBoolean(key, defaultSupplier);
        }

        /** 任意类型的项（擦除后就是 {@code ConfigValue}）。 */
        public <T> ConfigValue<T> define(String key, T defaultValue) {
            return declareValue(split(key), () -> defaultValue, nonNull(), Object.class);
        }

        /** 任意类型的项（路径表形态）。 */
        public <T> ConfigValue<T> define(List<String> key, T defaultValue) {
            return declareValue(key, () -> defaultValue, nonNull(), Object.class);
        }

        /** 带校验器的项。 */
        public <T> ConfigValue<T> define(String key, T defaultValue, Predicate<Object> validator) {
            return declareValue(split(key), () -> defaultValue, validator, Object.class);
        }

        /** 带校验器的项（路径表形态）。 */
        public <T> ConfigValue<T> define(List<String> key, T defaultValue, Predicate<Object> validator) {
            return declareValue(key, () -> defaultValue, validator, Object.class);
        }

        /** 带校验器、默认值由供应者给的项。 */
        public <T> ConfigValue<T> define(String key, Supplier<T> defaultSupplier, Predicate<Object> validator) {
            return declareValue(split(key), defaultSupplier, validator, Object.class);
        }

        /** 带校验器、默认值由供应者给的项（路径表形态）。 */
        public <T> ConfigValue<T> define(List<String> key, Supplier<T> defaultSupplier, Predicate<Object> validator) {
            return declareValue(key, defaultSupplier, validator, Object.class);
        }

        /** 带校验器与显式类型的项（上游用它把元素类型记进 spec）。 */
        public <T> ConfigValue<T> define(List<String> key, Supplier<T> defaultSupplier, Predicate<Object> validator,
                Class<?> clazz) {
            return declareValue(key, defaultSupplier, validator, clazz);
        }

        /**
         * 用一个现成的 {@link ValueSpec} 声明（上游的最终形态：其余 {@code define} 都归到它）。
         *
         * <p>上游字节码里这个方法只做三件事：拼当前节、把默认值写进存储、重置声明上下文——
         * <b>不校验默认值</b>。我们同一口径，见 {@link ConfigValue#get()} 的注释。
         */
        public <T> ConfigValue<T> define(List<String> key, ValueSpec spec, Supplier<T> defaultSupplier) {
            Objects.requireNonNull(spec, "spec");
            ConfigValue<T> value = new ConfigValue<>(this, fullPath(key), defaultSupplier, spec);
            values.add(value);
            return value;
        }

        // ------------------------------------------------------- defineInRange

        /** 泛型区间项：上游 {@code (String, V, V, V, Class<V>)}，模组自定义可比较类型走这条。 */
        public <V extends Comparable<? super V>> ConfigValue<V> defineInRange(
                String key, V defaultValue, V min, V max, Class<V> clazz) {
            return declareRange(split(key), () -> defaultValue, min, max, clazz);
        }

        /** 泛型区间项（路径表形态）。 */
        public <V extends Comparable<? super V>> ConfigValue<V> defineInRange(
                List<String> key, V defaultValue, V min, V max, Class<V> clazz) {
            return declareRange(key, () -> defaultValue, min, max, clazz);
        }

        /** 泛型区间项（默认值由供应者给）。 */
        public <V extends Comparable<? super V>> ConfigValue<V> defineInRange(
                String key, Supplier<V> defaultSupplier, V min, V max, Class<V> clazz) {
            return declareRange(split(key), defaultSupplier, min, max, clazz);
        }

        /** 泛型区间项（供应者 + 路径表）。 */
        public <V extends Comparable<? super V>> ConfigValue<V> defineInRange(
                List<String> key, Supplier<V> defaultSupplier, V min, V max, Class<V> clazz) {
            return declareRange(key, defaultSupplier, min, max, clazz);
        }

        /** 整数区间项。 */
        public IntValue defineInRange(String key, int defaultValue, int min, int max) {
            return declareInt(split(key), () -> defaultValue, min, max);
        }

        /** 整数区间项（路径表形态）。 */
        public IntValue defineInRange(List<String> key, int defaultValue, int min, int max) {
            return declareInt(key, () -> defaultValue, min, max);
        }

        /** 整数区间项（默认值由供应者给）。 */
        public IntValue defineInRange(String key, Supplier<Integer> defaultSupplier, int min, int max) {
            return declareInt(split(key), defaultSupplier, min, max);
        }

        /** 整数区间项（供应者 + 路径表）。 */
        public IntValue defineInRange(List<String> key, Supplier<Integer> defaultSupplier, int min, int max) {
            return declareInt(key, defaultSupplier, min, max);
        }

        /** 浮点区间项。 */
        public DoubleValue defineInRange(String key, double defaultValue, double min, double max) {
            return declareDouble(split(key), () -> defaultValue, min, max);
        }

        /** 浮点区间项（路径表形态）。 */
        public DoubleValue defineInRange(List<String> key, double defaultValue, double min, double max) {
            return declareDouble(key, () -> defaultValue, min, max);
        }

        /** 浮点区间项（默认值由供应者给）。 */
        public DoubleValue defineInRange(String key, Supplier<Double> defaultSupplier, double min, double max) {
            return declareDouble(split(key), defaultSupplier, min, max);
        }

        /** 浮点区间项（供应者 + 路径表）。 */
        public DoubleValue defineInRange(List<String> key, Supplier<Double> defaultSupplier, double min, double max) {
            return declareDouble(key, defaultSupplier, min, max);
        }

        /** 长整数区间项。 */
        public LongValue defineInRange(String key, long defaultValue, long min, long max) {
            return declareLong(split(key), () -> defaultValue, min, max);
        }

        /** 长整数区间项（路径表形态）。 */
        public LongValue defineInRange(List<String> key, long defaultValue, long min, long max) {
            return declareLong(key, () -> defaultValue, min, max);
        }

        /** 长整数区间项（默认值由供应者给）。 */
        public LongValue defineInRange(String key, Supplier<Long> defaultSupplier, long min, long max) {
            return declareLong(split(key), defaultSupplier, min, max);
        }

        /** 长整数区间项（供应者 + 路径表）。 */
        public LongValue defineInRange(List<String> key, Supplier<Long> defaultSupplier, long min, long max) {
            return declareLong(key, defaultSupplier, min, max);
        }

        // -------------------------------------------------------- defineInList

        /** 取值必须落在给定集合里。 */
        public <T> ConfigValue<T> defineInList(String key, T defaultValue, Collection<? extends T> acceptableValues) {
            return declareInList(split(key), () -> defaultValue, acceptableValues);
        }

        /** 取值必须落在给定集合里（默认值由供应者给）。 */
        public <T> ConfigValue<T> defineInList(
                String key, Supplier<T> defaultSupplier, Collection<? extends T> acceptableValues) {
            return declareInList(split(key), defaultSupplier, acceptableValues);
        }

        /** 取值必须落在给定集合里（路径表形态）。 */
        public <T> ConfigValue<T> defineInList(
                List<String> key, T defaultValue, Collection<? extends T> acceptableValues) {
            return declareInList(key, () -> defaultValue, acceptableValues);
        }

        /** 取值必须落在给定集合里（供应者 + 路径表）。 */
        public <T> ConfigValue<T> defineInList(
                List<String> key, Supplier<T> defaultSupplier, Collection<? extends T> acceptableValues) {
            return declareInList(key, defaultSupplier, acceptableValues);
        }

        // ------------------------------------------------------------ lists

        /** 列表项；{@code validator} 校验每个元素。 */
        public <T> ConfigValue<List<? extends T>> defineList(
                String key, List<? extends T> defaultValue, Predicate<Object> validator) {
            return declareList(split(key), () -> List.copyOf(defaultValue), validator);
        }

        /** 列表项（默认表由供应者给）。 */
        public <T> ConfigValue<List<? extends T>> defineList(
                String key, Supplier<List<? extends T>> defaultSupplier, Predicate<Object> validator) {
            return declareList(split(key), defaultSupplier, validator);
        }

        /** 列表项（路径表形态）。 */
        public <T> ConfigValue<List<? extends T>> defineList(
                List<String> key, List<? extends T> defaultValue, Predicate<Object> validator) {
            return declareList(key, () -> List.copyOf(defaultValue), validator);
        }

        /** 列表项（供应者 + 路径表）。 */
        public <T> ConfigValue<List<? extends T>> defineList(
                List<String> key, Supplier<List<? extends T>> defaultSupplier, Predicate<Object> validator) {
            return declareList(key, defaultSupplier, validator);
        }

        /** 空表也合法的列表项。 */
        public <T> ConfigValue<List<? extends T>> defineListAllowEmpty(
                String key, List<? extends T> defaultValue, Predicate<Object> validator) {
            return declareList(split(key), () -> List.copyOf(defaultValue), validator);
        }

        /** 空表也合法的列表项（默认表由供应者给）。 */
        public <T> ConfigValue<List<? extends T>> defineListAllowEmpty(
                String key, Supplier<List<? extends T>> defaultSupplier, Predicate<Object> validator) {
            return declareList(split(key), defaultSupplier, validator);
        }

        /** 空表也合法的列表项（路径表形态）。 */
        public <T> ConfigValue<List<? extends T>> defineListAllowEmpty(
                List<String> key, List<? extends T> defaultValue, Predicate<Object> validator) {
            return declareList(key, () -> List.copyOf(defaultValue), validator);
        }

        /** 空表也合法的列表项（供应者 + 路径表）。 */
        public <T> ConfigValue<List<? extends T>> defineListAllowEmpty(
                List<String> key, Supplier<List<? extends T>> defaultSupplier, Predicate<Object> validator) {
            return declareList(key, defaultSupplier, validator);
        }

        // ----------------------------------------------------------- defineEnum

        /**
         * 枚举项（二参形态）。白名单 = 该枚举的全部常量，取值方式 {@link EnumGetMethod#NAME_IGNORECASE}。
         *
         * <p>两者都照上游字节码：上游先 {@code getDeclaringClass().getEnumConstants()} 当白名单传给
         * 集合重载，集合重载再把 converter 缺省成 {@code NAME_IGNORECASE}。
         */
        public <V extends Enum<V>> EnumValue<V> defineEnum(String key, V defaultValue) {
            return defineEnum(split(key), defaultValue);
        }

        /** 枚举项（二参形态，路径表）。 */
        public <V extends Enum<V>> EnumValue<V> defineEnum(List<String> key, V defaultValue) {
            Class<V> clazz = typeOf(defaultValue);
            return declareEnumWithWhitelist(key, () -> defaultValue, EnumGetMethod.NAME_IGNORECASE,
                    allValues(clazz), clazz);
        }

        /** 枚举项 + 显式取值方式（白名单仍为全部常量，与上游一致）。 */
        public <V extends Enum<V>> EnumValue<V> defineEnum(String key, V defaultValue, EnumGetMethod converter) {
            return defineEnum(split(key), defaultValue, converter);
        }

        /** 枚举项 + 显式取值方式（路径表）。 */
        public <V extends Enum<V>> EnumValue<V> defineEnum(List<String> key, V defaultValue, EnumGetMethod converter) {
            Class<V> clazz = typeOf(defaultValue);
            return declareEnumWithWhitelist(key, () -> defaultValue, Objects.requireNonNull(converter, "converter"),
                    allValues(clazz), clazz);
        }

        /** 枚举项 + 白名单（varargs）。 */
        @SafeVarargs
        public final <V extends Enum<V>> EnumValue<V> defineEnum(String key, V defaultValue,
                V... acceptableValues) {
            return defineEnum(split(key), defaultValue, acceptableValues);
        }

        /** 枚举项 + 白名单（varargs，路径表）。 */
        @SafeVarargs
        public final <V extends Enum<V>> EnumValue<V> defineEnum(List<String> key, V defaultValue,
                V... acceptableValues) {
            return defineEnum(key, defaultValue, EnumGetMethod.NAME_IGNORECASE, acceptableValues);
        }

        /** 枚举项 + 显式取值方式 + 白名单（varargs）。 */
        @SafeVarargs
        public final <V extends Enum<V>> EnumValue<V> defineEnum(String key, V defaultValue,
                EnumGetMethod converter, V... acceptableValues) {
            return defineEnum(split(key), defaultValue, converter, acceptableValues);
        }

        /** 枚举项 + 显式取值方式 + 白名单（varargs，路径表）。 */
        @SafeVarargs
        public final <V extends Enum<V>> EnumValue<V> defineEnum(List<String> key, V defaultValue,
                EnumGetMethod converter, V... acceptableValues) {
            return defineEnum(key, defaultValue, converter, Arrays.asList(acceptableValues));
        }

        /** 枚举项 + 白名单（集合形态）。 */
        public <V extends Enum<V>> EnumValue<V> defineEnum(String key, V defaultValue,
                Collection<V> acceptableValues) {
            return defineEnum(split(key), defaultValue, acceptableValues);
        }

        /** 枚举项 + 白名单（集合形态，路径表）。 */
        public <V extends Enum<V>> EnumValue<V> defineEnum(List<String> key, V defaultValue,
                Collection<V> acceptableValues) {
            return defineEnum(key, defaultValue, EnumGetMethod.NAME_IGNORECASE, acceptableValues);
        }

        /** 枚举项 + 显式取值方式 + 白名单（集合形态）。 */
        public <V extends Enum<V>> EnumValue<V> defineEnum(String key, V defaultValue,
                EnumGetMethod converter, Collection<V> acceptableValues) {
            return defineEnum(split(key), defaultValue, converter, acceptableValues);
        }

        /** 枚举项 + 显式取值方式 + 白名单（集合形态，路径表）。 */
        public <V extends Enum<V>> EnumValue<V> defineEnum(List<String> key, V defaultValue,
                EnumGetMethod converter, Collection<V> acceptableValues) {
            List<V> allowed = new ArrayList<>(Objects.requireNonNull(acceptableValues, "acceptableValues"));
            return declareEnumWithWhitelist(key, () -> defaultValue, Objects.requireNonNull(converter, "converter"),
                    allowed, typeOf(defaultValue));
        }

        /** 枚举项 + 谓词（缺省取值方式 {@code NAME_IGNORECASE}）。 */
        public <V extends Enum<V>> EnumValue<V> defineEnum(String key, V defaultValue, Predicate<Object> validator) {
            return defineEnum(split(key), defaultValue, validator);
        }

        /** 枚举项 + 谓词（路径表）。 */
        public <V extends Enum<V>> EnumValue<V> defineEnum(List<String> key, V defaultValue,
                Predicate<Object> validator) {
            return defineEnum(key, defaultValue, EnumGetMethod.NAME_IGNORECASE, validator);
        }

        /** 枚举项 + 显式取值方式 + 谓词。 */
        public <V extends Enum<V>> EnumValue<V> defineEnum(String key, V defaultValue,
                EnumGetMethod converter, Predicate<Object> validator) {
            return defineEnum(split(key), defaultValue, converter, validator);
        }

        /** 枚举项 + 显式取值方式 + 谓词（路径表）。 */
        public <V extends Enum<V>> EnumValue<V> defineEnum(List<String> key, V defaultValue,
                EnumGetMethod converter, Predicate<Object> validator) {
            return declareEnum(key, () -> defaultValue, Objects.requireNonNull(converter, "converter"),
                    Objects.requireNonNull(validator, "validator"), typeOf(defaultValue), List.of(), false);
        }

        /** 枚举项 + 供应者 + 谓词 + 显式枚举类型（缺省取值方式 {@code NAME_IGNORECASE}）。 */
        public <V extends Enum<V>> EnumValue<V> defineEnum(String key, Supplier<V> defaultSupplier,
                Predicate<Object> validator, Class<V> clazz) {
            return defineEnum(split(key), defaultSupplier, validator, clazz);
        }

        /** 枚举项 + 供应者 + 谓词 + 显式枚举类型（路径表）。 */
        public <V extends Enum<V>> EnumValue<V> defineEnum(List<String> key, Supplier<V> defaultSupplier,
                Predicate<Object> validator, Class<V> clazz) {
            return defineEnum(key, defaultSupplier, EnumGetMethod.NAME_IGNORECASE, validator, clazz);
        }

        /** 枚举项 + 供应者 + 显式取值方式 + 谓词 + 显式枚举类型。 */
        public <V extends Enum<V>> EnumValue<V> defineEnum(String key, Supplier<V> defaultSupplier,
                EnumGetMethod converter, Predicate<Object> validator, Class<V> clazz) {
            return defineEnum(split(key), defaultSupplier, converter, validator, clazz);
        }

        /** 枚举项 + 供应者 + 显式取值方式 + 谓词 + 显式枚举类型（路径表）。 */
        public <V extends Enum<V>> EnumValue<V> defineEnum(List<String> key, Supplier<V> defaultSupplier,
                EnumGetMethod converter, Predicate<Object> validator, Class<V> clazz) {
            return declareEnum(key, Objects.requireNonNull(defaultSupplier, "defaultSupplier"),
                    Objects.requireNonNull(converter, "converter"), Objects.requireNonNull(validator, "validator"),
                    Objects.requireNonNull(clazz, "clazz"), List.of(), false);
        }

        /** 结束声明，产出一份 spec。 */
        public ForgeConfigSpec build() {
            return new ForgeConfigSpec(values, buildValues(values));
        }

        /**
         * 把每个声明的默认值按路径写进一份 nightconfig 内存容器——上游 {@code build()} 做的是同一件事，
         * 也是 {@link ForgeConfigSpec#getRaw} 一族的答案来源。
         *
         * <p><b>为什么要真的建一份容器，而不是自己去实现 {@code getRaw}</b>：上游 {@code getRaw(String)} 与
         * {@code getRaw(List)} 是 {@code UnmodifiableConfig} 的 default/abstract 成员，由
         * {@code UnmodifiableConfigWrapper} 继承下来。自己再写一份就是同一个语义两个实现，读者分不清哪个是真的。
         */
        private static UnmodifiableConfig buildValues(List<ConfigValue<?>> declared) {
            Config config = Config.inMemory();
            for (ConfigValue<?> value : declared) {
                config.set(value.getPath(), value.get());
            }
            return config;
        }

        // ------------------------------------------------------------- 内部实现

        private BooleanValue declareBoolean(List<String> key, Supplier<Boolean> defaultSupplier) {
            return declare(new BooleanValue(this, fullPath(key), defaultSupplier,
                    takeSpec(defaultSupplier, value -> value instanceof Boolean, Boolean.class)));
        }

        private <T> ConfigValue<T> declareValue(List<String> key, Supplier<T> defaultSupplier,
                Predicate<Object> validator, Class<?> clazz) {
            return declare(new ConfigValue<>(this, fullPath(key), defaultSupplier,
                    takeSpec(defaultSupplier, validator, clazz)));
        }

        private <V extends Comparable<? super V>> ConfigValue<V> declareRange(List<String> key,
                Supplier<V> defaultSupplier, V min, V max, Class<V> clazz) {
            Objects.requireNonNull(clazz, "clazz");
            Range<V> range = new Range<>(clazz, min, max);
            pendingComments.add("Range: " + range);
            return declare(new ConfigValue<>(this, fullPath(key), defaultSupplier,
                    takeSpec(defaultSupplier, range, clazz, range)));
        }

        private IntValue declareInt(List<String> key, Supplier<Integer> defaultSupplier, int min, int max) {
            Range<Integer> range = new Range<>(Integer.class, min, max);
            pendingComments.add("Range: " + range);
            return declare(new IntValue(this, fullPath(key), defaultSupplier,
                    takeSpec(defaultSupplier, range, Integer.class, range)));
        }

        private DoubleValue declareDouble(List<String> key, Supplier<Double> defaultSupplier, double min, double max) {
            Range<Double> range = new Range<>(Double.class, min, max);
            pendingComments.add("Range: " + range);
            return declare(new DoubleValue(this, fullPath(key), defaultSupplier,
                    takeSpec(defaultSupplier, range, Double.class, range)));
        }

        private LongValue declareLong(List<String> key, Supplier<Long> defaultSupplier, long min, long max) {
            Range<Long> range = new Range<>(Long.class, min, max);
            pendingComments.add("Range: " + range);
            return declare(new LongValue(this, fullPath(key), defaultSupplier,
                    takeSpec(defaultSupplier, range, Long.class, range)));
        }

        private <T> ConfigValue<T> declareInList(List<String> key, Supplier<T> defaultSupplier,
                Collection<? extends T> acceptableValues) {
            List<T> allowed = List.copyOf(Objects.requireNonNull(acceptableValues, "acceptableValues"));
            return declare(new ConfigValue<>(this, fullPath(key), defaultSupplier,
                    takeSpec(defaultSupplier, allowed::contains, Object.class)));
        }

        private <T> ConfigValue<List<? extends T>> declareList(List<String> key,
                Supplier<List<? extends T>> defaultSupplier, Predicate<Object> elementValidator) {
            return declare(new ConfigValue<>(this, fullPath(key), defaultSupplier,
                    takeSpec(defaultSupplier, listOf(elementValidator), List.class)));
        }

        /**
         * 20 条 {@code defineEnum} 的唯一落点。
         *
         * <p>五样数据在这里一次成型：路径、默认值供应者、{@code EnumGetMethod}、枚举类型、白名单。
         * 白名单同时充当校验器（{@code acceptance} 由同一个集合派生），不存两份。
         *
         * <p>上游还会把「允许的取值」写成一行注释（字节码里 {@code Collectors.joining(", ")} 后接
         * {@code comment(...)}），这里照做——玩家在配置文件里看到的就是哪些值能写。
         */
        private <V extends Enum<V>> EnumValue<V> declareEnum(List<String> key, Supplier<V> defaultSupplier,
                EnumGetMethod converter, Predicate<Object> acceptance, Class<V> clazz,
                List<V> allowedValues, boolean whitelistDeclared) {
            pendingComments.add("Allowed Values: " + names(clazz, acceptance));
            ValueSpec spec = takeSpec(defaultSupplier, acceptance, clazz);
            return declare(new EnumValue<>(this, fullPath(key), defaultSupplier, converter, clazz,
                    allowedValues, whitelistDeclared, spec));
        }

        /** 白名单形态的统一入口：白名单既是数据也是校验器，共用同一个实例。 */
        private <V extends Enum<V>> EnumValue<V> declareEnumWithWhitelist(List<String> key,
                Supplier<V> defaultSupplier, EnumGetMethod converter, List<V> allowedValues, Class<V> clazz) {
            List<V> allowed = List.copyOf(allowedValues);
            return declareEnum(key, defaultSupplier, converter, allowed::contains, clazz, allowed, true);
        }

        private <V extends ConfigValue<?>> V declare(V value) {
            values.add(value);
            return value;
        }

        private static <V extends Enum<V>> Class<V> typeOf(V defaultValue) {
            return Objects.requireNonNull(defaultValue, "defaultValue").getDeclaringClass();
        }

        /** 该枚举的全部常量（上游二参族先把它们当白名单传下去）。 */
        private static <V extends Enum<V>> List<V> allValues(Class<V> clazz) {
            return Arrays.asList(clazz.getEnumConstants());
        }

        /** 上游把白名单写进注释时用的是枚举常量名，按 {@code ", "} 连接。 */
        private static <V extends Enum<V>> String names(Class<V> clazz, Predicate<Object> shown) {
            return Arrays.stream(clazz.getEnumConstants())
                    .filter(shown)
                    .map(Enum::name)
                    .collect(Collectors.joining(", "));
        }

        private List<String> fullPath(List<String> key) {
            List<String> full = new ArrayList<>(currentPath.size() + key.size());
            full.addAll(currentPath);
            full.addAll(key);
            return List.copyOf(full);
        }

        private ValueSpec takeSpec(Supplier<?> defaultSupplier, Predicate<Object> validator, Class<?> clazz) {
            return takeSpec(defaultSupplier, validator, clazz, null);
        }

        /**
         * 取走「下一个声明」的上下文并清空它。
         *
         * <p>上游同一口径：注释、翻译键、重启标记只对它后面那一个声明生效；
         * 不清空会让第二条配置莫名带上第一条的注释，而玩家看到的是一份错位的配置文件。
         */
        private ValueSpec takeSpec(Supplier<?> defaultSupplier, Predicate<Object> validator, Class<?> clazz,
                Range<?> range) {
            ValueSpec spec = new ValueSpec(defaultSupplier, validator, range, clazz,
                    pendingComments.isEmpty() ? null : String.join(LINE_SEPARATOR, pendingComments),
                    pendingLangKey, pendingWorldRestart);
            pendingComments.clear();
            pendingLangKey = null;
            pendingWorldRestart = false;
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
