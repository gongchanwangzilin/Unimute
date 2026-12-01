package net.minecraftforge.client.model.generators.loaders;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import com.google.gson.JsonObject;
import net.minecraft.class_2960;
import net.minecraft.class_811;
import net.minecraftforge.client.model.generators.CustomLoaderBuilder;
import net.minecraftforge.client.model.generators.ModelBuilder;
import net.minecraftforge.common.data.ExistingFileHelper;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.model.generators.loaders.SeparateTransformsModelBuilder}
 * （上游原文：{@code public class SeparateTransformsModelBuilder<T extends ModelBuilder<T>> extends
 * CustomLoaderBuilder<T>}，loader id 是 {@code forge:separate_transforms}）。
 *
 * <p>模组用它把「同一个物品在不同 {@code display} 上下文里用不同模型」表达成一份模型：
 * {@code base(T)} 是共用底模型，{@code perspective(ItemDisplayContext, T)} 按上下文覆盖。
 *
 * <p>真实引用点：车万女仆 {@code ItemModelGenerator} 调 {@code SeparateTransformsModelBuilder.base(ModelBuilder)}、
 * {@code perspective(ItemDisplayContext, ModelBuilder)}（javap 出来的两个描述符与下面一致，
 * 经 {@code ItemModelBuilder.customLoader(BiFunction)} 接线）。
 *
 * <p><b>已实现</b>：{@code begin}、构造器、{@code base(T)}、{@code perspective(ItemDisplayContext, T)}
 * ——纯参数累积，{@code perspective} 的键取 {@code class_811.method_15434()}（{@code getSerializedName}，
 * 枚举在 {@code javap -p} 上直接声明了它，与上游 {@code perspective.m_7912_()} 同一个成员）。
 *
 * <p><b>未实现</b>：{@code toJson(JsonObject)}——上游要写 {@code "base": base.toJson()} 与
 * {@code "perspectives": {<ctx>: child.toJson()}}，即**逐个子模型序列化**，靠的是
 * {@code ModelBuilder.toJson()}；本仓的 {@code ModelBuilder} 没有这个方法（它只收纹理键与父模型，
 * 没有元素/loader/显示变换的序列化端），所以这里抛 {@link UnsupportedOperationException}，
 * 而不是写出一份 {@code "perspectives": {}} 的假模型。补上 {@code ModelBuilder.toJson()} 后这一条才能落地。
 */
public class SeparateTransformsModelBuilder<T extends ModelBuilder<T>> extends CustomLoaderBuilder<T> {

    /** 上游 {@code begin(T, ExistingFileHelper)}：链的起点。 */
    public static <T extends ModelBuilder<T>> SeparateTransformsModelBuilder<T> begin(T parent,
            ExistingFileHelper existingFileHelper) {
        return new SeparateTransformsModelBuilder<>(parent, existingFileHelper);
    }

    private T base;
    private final Map<String, T> childModels = new LinkedHashMap<>();

    protected SeparateTransformsModelBuilder(T parent, ExistingFileHelper existingFileHelper) {
        super(new class_2960("forge:separate_transforms"), parent, existingFileHelper);
    }

    /** 共用底模型。 */
    public SeparateTransformsModelBuilder<T> base(T modelBuilder) {
        this.base = Objects.requireNonNull(modelBuilder, "modelBuilder must not be null");
        return this;
    }

    /** 按显示上下文覆盖模型；键是上下文的序列化名（{@code gui}/{@code ground}/{@code head}…）。 */
    public SeparateTransformsModelBuilder<T> perspective(class_811 perspective, T modelBuilder) {
        class_811 context = Objects.requireNonNull(perspective, "layer must not be null");
        this.childModels.put(context.method_15434(), Objects.requireNonNull(modelBuilder, "modelBuilder must not be null"));
        return this;
    }

    /**
     * 上游在这里把 base 与每个上下文的子模型各自序列化进 json。
     *
     * @throws UnsupportedOperationException 本仓 {@code ModelBuilder} 没有 {@code toJson()}，
     *         逐个子模型序列化做不到；写空 {@code perspectives} 等于交付一份假模型
     */
    @Override
    public JsonObject toJson(JsonObject json) {
        throw new UnsupportedOperationException(
                "SeparateTransformsModelBuilder.toJson：上游要逐个子模型调用 ModelBuilder.toJson() "
                        + "（写 \"base\" 与 \"perspectives\"），本仓 ModelBuilder 没有这个成员，"
                        + "序列化不出来。base=" + (base == null ? "<none>" : base.getLocation())
                        + " perspectives=" + childModels.keySet());
    }
}
