package net.minecraftforge.client.model.generators;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import com.google.common.collect.Multimap;
import com.google.common.collect.MultimapBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.class_2248;
import net.minecraft.class_2769;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.model.generators.MultiPartBlockStateBuilder}
 * （上游原文：{@code public final class MultiPartBlockStateBuilder implements IGeneratedBlockState}，
 * 字段 {@code parts}/{@code owner}，成员 {@code part()}/{@code addPart}/{@code toJson()} 与内部类
 * {@code PartBuilder}）。
 *
 * <p>模组用它拼 {@code multipart} 形态的方块状态：{@code part()} 开一段，
 * {@code ConfiguredModel.Builder} 里挂模型，{@code addModel()} 落定，再 {@code condition(...)} 挂条件。
 * 真实引用点：Create 的 {@code BlockStateGen}/{@code MetalBarsGen}/{@code GirderBlockStateGenerator}、
 * Farmer's Delight 的 {@code BlockStates}——javap 出来的调用序列是
 * {@code part()LConfiguredModel$Builder;} → {@code ConfiguredModel$Builder.addModel()Ljava/lang/Object;}
 * → {@code checkcast PartBuilder} → {@code PartBuilder.condition(Property, Comparable...)} /
 * {@code PartBuilder.end()}。
 *
 * <p><b>已实现</b>：类身份（含 {@code PartBuilder} 类型本身，模组字节码里有
 * {@code checkcast MultiPartBlockStateBuilder$PartBuilder}）、{@code part()}、
 * {@code PartBuilder} 的 {@code condition}/{@code useOr}/{@code end}/{@code canApplyTo}/{@code toJson}、
 * {@link #toJson()}（整份 {@code {"multipart":[…]}}），以及两个公开字段。
 *
 * <p><b>为什么必须实现序列化而不是让它继续抛</b>：模组调 {@code part()} 是<b>有意的</b>——
 * 它要在数据生成期拼出一份方块状态。抛 {@code UnsupportedOperationException} 意味着这一类方块在
 * 生成阶段直接断链；而「先返回 builder、写 json 时抛」只是把失败挪后一步，两者都不是我们想要的结局。
 * 现在条件与模型都按上游格式写出来：{@code when}（AND 或 {@code OR} 取决于 {@code useOr}）与
 * {@code apply}（模型名 + 非默认的 {@code x}/{@code y}/{@code uvlock}）。
 *
 * <p><b>仍未实现（不声明，调用即 {@code NoSuchMethodError}）</b>：
 * 上游的 {@code PartBuilder.nestedGroup()} 与 {@code PartBuilder.ConditionGroup}（嵌套条件组）——
 * 语料扫下来只有 {@code condition}/{@code end}，且它需要一套独立的条件组序列化端；
 * 以及上游 {@code PartBuilder.models}（类型是 {@code BlockStateProvider.ConfiguredModelList}，
 * 本仓没有那个嵌套类，声明成别的类型会让模组的 {@code getfield} 拿到 {@code NoSuchFieldError}）。
 */
public final class MultiPartBlockStateBuilder {

    private final List<PartBuilder> parts = new ArrayList<>();

    private final class_2248 owner;

    /** 当前这一段：{@code part()} 开，{@code addModel()} 落定。没有模型落定的段不进 parts。 */
    private PartBuilder current;

    public MultiPartBlockStateBuilder(class_2248 owner) {
        this.owner = Objects.requireNonNull(owner, "owner");
    }

    /**
     * 开一段新的 part：返回上游那个 {@code ConfiguredModel.Builder}，它的 {@code addModel()}
     * 会把刚配好的模型挂到这一段上，并把这一段交还给你（模组紧接着 {@code checkcast PartBuilder}）。
     */
    public ConfiguredModel.Builder part() {
        this.current = new PartBuilder();
        return ConfiguredModel.builder(this);
    }

    /** 上游这一段是包内可见：{@code addModel()} 的落定回调。返回被挂上的那一段。 */
    MultiPartBlockStateBuilder addPart(PartBuilder part) {
        this.parts.add(Objects.requireNonNull(part, "part"));
        return this;
    }

    /**
     * {@code ConfiguredModel.Builder.addModel()} 的落点：把模型挂到 {@link #part()} 开出的那一段上。
     *
     * <p>没开段就落定是调用顺序错（模组字节码里 {@code part()} 一定在前），带原因抛——
     * 静默新建一段会让模型挂到一段条件为空的 part 上，而 json 看起来完全正常。
     */
    PartBuilder attachModel(ConfiguredModel model) {
        PartBuilder part = current;
        if (part == null) {
            throw new IllegalStateException(
                    "MultiPartBlockStateBuilder.attachModel：addModel() 之前没有 part()，模型不知道挂到哪一段");
        }
        part.models.add(Objects.requireNonNull(model, "model"));
        if (!parts.contains(part)) {
            addPart(part);
        }
        return part;
    }

    /**
     * 整份 {@code multipart} json：{@code {"multipart": [{"when": …, "apply": …}, …]}}。
     *
     * @throws IllegalStateException 一段模型都没落定时——写出 {@code {"multipart": []}} 等于交付一份
     *         空方块状态（方块会渲染成空气），而日志上什么都没有
     */
    public JsonObject toJson() {
        if (parts.isEmpty()) {
            throw new IllegalStateException(
                    "MultiPartBlockStateBuilder.toJson()：没有任何一段落定过模型（part() 之后必须 addModel()）。"
                            + " 写出空的 \"multipart\" 数组等于交付一份空方块状态。 owner=" + owner);
        }
        JsonArray rendered = new JsonArray();
        for (PartBuilder part : parts) {
            rendered.add(part.toJson());
        }
        JsonObject root = new JsonObject();
        root.add("multipart", rendered);
        return root;
    }

    /** 一段 part：一组模型 + 一组条件。 */
    public class PartBuilder {

        /**
         * 上游语义：本段的条件「任一成立即应用」，默认是「全部成立」。
         *
         * <p>落成 json 的差别是实打实的：默认写 {@code "when": {"prop": "v1", "other": "v2"}}（同层 AND），
         * {@code useOr} 为真时写成 {@code "when": {"OR": [{"prop": "v1"}, {"other": "v2"}]}}。
         * 读者在 {@link #toJson()} 里——这个字段决定那一次序列化走哪一支。
         */
        public boolean useOr;

        /** 属性 → 允许的值。上游是 Guava {@code MultimapBuilder.linkedHashKeys().arrayListValues()}。 */
        public final Multimap<class_2769<?>, Comparable<?>> conditions =
                MultimapBuilder.linkedHashKeys().arrayListValues().build();

        /** 嵌套条件组：上游的 {@code ConditionGroup} 本仓未实现（见类注释），这里只有登记位。 */
        public final List<Object> nestedConditionGroups = new ArrayList<>();

        /** 这一段的模型，按 {@code addModel()} 的调用顺序。上游字段类型是 {@code ConfiguredModelList}。 */
        private final List<ConfiguredModel> models = new ArrayList<>();

        PartBuilder() {
        }

        /** 任一条件成立即应用（上游默认是全部成立）。 */
        public PartBuilder useOr() {
            this.useOr = true;
            return this;
        }

        /**
         * 给这一段加一条条件：属性 + 一组允许值。
         *
         * <p>上游用 {@code Preconditions} 拒掉四类输入（null 属性、null 值表、空值表、重复属性、
         * 属性不适用于该方块、已有嵌套组时再加普通条件），这里逐条照做——拒绝而不是静默覆盖。
         */
        @SafeVarargs
        public final <T extends Comparable<T>> PartBuilder condition(class_2769<T> prop, T... values) {
            class_2769<T> property = Objects.requireNonNull(prop, "Property must not be null");
            T[] allowed = Objects.requireNonNull(values, "Value list must not be null");
            if (allowed.length == 0) {
                throw new IllegalArgumentException("Value list must not be empty");
            }
            if (conditions.containsKey(property)) {
                throw new IllegalArgumentException(
                        "Cannot set condition for property \"" + property.method_11899() + "\" more than once");
            }
            if (!canApplyTo(owner)) {
                throw new IllegalArgumentException(
                        "IProperty " + property + " is not valid for the block " + owner);
            }
            if (!nestedConditionGroups.isEmpty()) {
                throw new IllegalStateException(
                        "Can't have normal conditions if there are already nested condition groups");
            }
            this.conditions.putAll(property, Arrays.asList(allowed));
            return this;
        }

        /** 这段的终点：回到 {@link MultiPartBlockStateBuilder}。 */
        public MultiPartBlockStateBuilder end() {
            return MultiPartBlockStateBuilder.this;
        }

        /** 当前登记的属性是否都属于这个方块的状态定义。 */
        public boolean canApplyTo(class_2248 block) {
            return block.method_9595().method_11659().containsAll(conditions.keySet());
        }

        /**
         * 这一段的 json：{@code {"when": …, "apply": …}}；没有条件时 {@code when} 整个不出现
         * （上游就是「无条件 = 恒应用」，写成 {@code "when": {}} 会被 MC 判成非法状态文件）。
         */
        public JsonObject toJson() {
            if (models.isEmpty()) {
                throw new IllegalStateException("PartBuilder.toJson()：这一段没有模型（addModel() 没调过）");
            }
            JsonObject part = new JsonObject();
            Optional<JsonObject> when = whenJson();
            when.ifPresent(json -> part.add("when", json));
            if (models.size() == 1) {
                part.add("apply", applyJson(models.get(0)));
            } else {
                JsonArray apply = new JsonArray();
                for (ConfiguredModel model : models) {
                    apply.add(applyJson(model));
                }
                part.add("apply", apply);
            }
            return part;
        }

        /** 条件那一半：{@code useOr} 决定同一批条件写成 AND 同层对象还是 {@code OR} 数组。 */
        private Optional<JsonObject> whenJson() {
            if (conditions.isEmpty()) {
                return Optional.empty();
            }
            JsonObject when = new JsonObject();
            if (useOr) {
                JsonArray any = new JsonArray();
                for (class_2769<?> property : conditions.keySet()) {
                    JsonObject one = new JsonObject();
                    one.add(property.method_11899(), valuesJson(property, conditions.get(property)));
                    any.add(one);
                }
                when.add("OR", any);
                return Optional.of(when);
            }
            for (class_2769<?> property : conditions.keySet()) {
                when.add(property.method_11899(), valuesJson(property, conditions.get(property)));
            }
            return Optional.of(when);
        }

        /**
         * 一个属性的允许值：单值写成标量（{@code "open": "true"}），多值写成数组
         * （{@code "facing": ["north","south"]}）——两种形态 MC 的方块状态读法都认，
         * 写成标量的那一支更贴近模组手写的状态文件。
         */
        private com.google.gson.JsonElement valuesJson(
                class_2769<?> property, java.util.Collection<Comparable<?>> values) {
            if (values.size() == 1) {
                return new com.google.gson.JsonPrimitive(valueName(property, values.iterator().next()));
            }
            JsonArray rendered = new JsonArray();
            for (Comparable<?> value : values) {
                rendered.add(valueName(property, value));
            }
            return rendered;
        }

        /** 模型那一半：{@code model} 恒有，{@code x}/{@code y}/{@code uvlock} 只在非默认时出现。 */
        private JsonObject applyJson(ConfiguredModel model) {
            JsonObject apply = new JsonObject();
            apply.addProperty("model", model.model.getLocation().toString());
            if (model.rotationX != 0) {
                apply.addProperty("x", model.rotationX);
            }
            if (model.rotationY != 0) {
                apply.addProperty("y", model.rotationY);
            }
            if (model.uvLock) {
                apply.addProperty("uvlock", true);
            }
            return apply;
        }
    }

    /**
     * 属性值的名字（{@code method_11901} = 上游 {@code Property#getName(T)}）：
     * 布尔属性给 {@code "true"}/{@code "false"}，枚举属性给它登记的 {@code toString}。
     *
     * <p>为什么必须走属性自己的这个方法，而不是 {@code value.toString()}：方块状态文件里的值是
     * <b>属性登记的名字</b>，两者在自定义属性上不相等（{@code toString} 是调试用的），拿它去写文件
     * 得到的是 MC 读不出来的状态。
     */
    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> String valueName(class_2769<T> property, Comparable<?> value) {
        return property.method_11901((T) value);
    }
}
