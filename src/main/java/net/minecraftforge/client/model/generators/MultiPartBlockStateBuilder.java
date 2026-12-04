package net.minecraftforge.client.model.generators;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import com.google.common.collect.Multimap;
import com.google.common.collect.MultimapBuilder;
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
 * {@code checkcast MultiPartBlockStateBuilder$PartBuilder}）、{@code PartBuilder} 的
 * {@code condition}/{@code useOr}/{@code end}/{@code canApplyTo} 与两个公开字段。
 *
 * <p><b>未实现（抛 {@link UnsupportedOperationException}，不返回假值）</b>：
 * <ul>
 *   <li>{@link #part()}：上游返回 {@code ConfiguredModel.builder(this)}，并由
 *       {@code ConfiguredModel.Builder.addModel()} 把结果挂到这一段上。本仓的
 *       {@code ConfiguredModel.Builder} 没有 {@code builder(PartBuilder)} 入口，也没有
 *       {@code addModel()}/{@code buildLast()}（模组字节码里那两个描述符是真的：
 *       {@code addModel()Ljava/lang/Object;}、{@code buildLast()LConfiguredModel;}），
 *       所以这里返回一个「必然在下一步断链」的 builder 等于返回假值，改为立即抛。</li>
 *   <li>{@link #toJson()}：上游逐段序列化（{@code PartBuilder.toJson()} → 条件 json + 模型 json），
 *       其中模型 json 来自 {@code BlockStateProvider.ConfiguredModelList#toJSON()}，本仓没有这个嵌套类；
 *       写成 {@code {"multipart": []}} 就是交一份空状态，故抛。</li>
 *   <li>上游的 {@code PartBuilder.nestedGroup()} 与 {@code PartBuilder.ConditionGroup}（嵌套条件组）：
 *       没有模组引用点（语料扫下来只有 {@code condition}/{@code end}），且它依赖同一套
 *       {@code ConfiguredModelList} 序列化端，一并不声明。</li>
 * </ul>
 */
public final class MultiPartBlockStateBuilder {

    private final List<PartBuilder> parts = new ArrayList<>();

    private final class_2248 owner;

    public MultiPartBlockStateBuilder(class_2248 owner) {
        this.owner = Objects.requireNonNull(owner, "owner");
    }

    /**
     * 开一段新的 part。
     *
     * @throws UnsupportedOperationException 本仓 {@code ConfiguredModel.Builder} 缺少
     *         {@code builder(PartBuilder)} / {@code addModel()} / {@code buildLast()}，
     *         这一段永远落不了地（见类注释）
     */
    public ConfiguredModel.Builder part() {
        throw new UnsupportedOperationException(
                "MultiPartBlockStateBuilder.part()：上游返回 ConfiguredModel.builder(this) 并由 "
                        + "ConfiguredModel.Builder.addModel() 落到这一段上，本仓 ConfiguredModel.Builder 没有 "
                        + "builder(PartBuilder)/addModel()/buildLast()，返回它等于返回一个断链的构建器。"
                        + " owner=" + owner + " parts=" + parts.size());
    }

    /** 上游这一段是包内可见：{@code part()} 的落定回调。 */
    MultiPartBlockStateBuilder addPart(PartBuilder part) {
        this.parts.add(Objects.requireNonNull(part, "part"));
        return this;
    }

    /**
     * 整份 {@code multipart} json。
     *
     * @throws UnsupportedOperationException 逐段模型序列化需要
     *         {@code BlockStateProvider.ConfiguredModelList}，本仓没有（见类注释）
     */
    public JsonObject toJson() {
        throw new UnsupportedOperationException(
                "MultiPartBlockStateBuilder.toJson()：上游逐段序列化 PartBuilder（条件 json + "
                        + "BlockStateProvider.ConfiguredModelList#toJSON() 的模型 json），本仓没有 "
                        + "ConfiguredModelList；写出空的 \"multipart\" 数组等于交付一份空方块状态。"
                        + " parts=" + parts.size());
    }

    /**
     * 一段 part：一组模型 + 一组条件。
     *
     * <p>上游的 {@code public BlockStateProvider.ConfiguredModelList models} 字段在这里**不声明**：
     * 那个嵌套类本仓没有，声明成别的类型会让模组的 {@code getfield} 拿到
     * {@code NoSuchFieldError}（描述符对不上），比缺字段更难查。语料里没有模组读这个字段。
     */
    public class PartBuilder {

        /**
         * 上游语义：本段的条件「任一成立即应用」，默认是「全部成立」。
         *
         * <p>落成 json 时的差别是实打实的：默认写 {@code "when": {"prop": "v1"}}（多属性时是同层的 AND 对象），
         * {@code useOr} 为真时写成 {@code "when": {"OR": [{"prop": "v1"}, {"prop": "v2"}]}}。
         *
         * <p><b>为什么它现在没有读者（审计器把它报成 write-only，判得对但性质不是静默错）</b>：
         * 读它的地方是 {@link #toJson()} 里逐段序列化条件的那一段，而**本仓根本没有那个序列化器**
         * （缺 {@code BlockStateProvider.ConfiguredModelList}）。所以本类今天**写不出任何 json**——
         * {@link #toJson()} 直接抛 {@code UnsupportedOperationException}。
         * 也就是说这个字段不会导致「静默产出 OR/AND 写反的方块状态」：产出这一步是响亮失败的。
         * 真正的债是「multipart 序列化未实现」，登记在类注释里，不另立一条。
         */
        public boolean useOr;

        /** 属性 → 允许的值。上游是 Guava {@code MultimapBuilder.linkedHashKeys().arrayListValues()}。 */
        public final Multimap<class_2769<?>, Comparable<?>> conditions =
                MultimapBuilder.linkedHashKeys().arrayListValues().build();

        /** 嵌套条件组：上游的 {@code ConditionGroup} 本仓未实现（见类注释），这里只有登记位。 */
        public final List<Object> nestedConditionGroups = new ArrayList<>();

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
    }
}
