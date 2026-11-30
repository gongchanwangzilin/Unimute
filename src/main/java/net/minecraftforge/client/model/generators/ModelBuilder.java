package net.minecraftforge.client.model.generators;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.class_2960;

/**
 * 模型构建器（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.model.generators.ModelBuilder<T extends ModelBuilder<T>>}）。
 *
 * <p>上游是链式的：{@code texture(...).parent(...).element()...}，泛型自返回类型擦除后就是
 * {@link ModelBuilder}——模组字节码里的描述符是 {@code (...)Lnet/minecraftforge/client/model/generators/ModelBuilder;}，
 * 所以这里把返回值写成 {@code T}，擦除后与上游一致。
 *
 * <p><b>类层级按上游</b>：它是 {@link ModelFile} 的子类（上游 javap 原文：{@code ModelBuilder<T …>
 * extends ModelFile}）。写成并列会让模组字节里的 {@code checkcast ModelFile} 在验证期失败。
 *
 * <p><b>实现范围</b>：{@link #texture(String, class_2960)} 与 {@link #parent(String)} /
 * {@link #parent(ModelFile)}——它们只是把声明收进这张构建器（模型的父子关系与纹理键值），**不写任何文件**：
 * 我们没有数据生成器的输出端。没实现的成员（{@code element()}、{@code loader()}、{@code renderType()} 等）
 * 不在此声明，调用会得到 {@code NoSuchMethodError}，而不是一个静默丢弃的调用。
 */
@SuppressWarnings("unchecked")
public class ModelBuilder<T extends ModelBuilder<T>> extends ModelFile {

    private final ModelFile modelFile;

    /**
     * 纹理槽位 → 纹理位置。**类型与上游一致是 {@code Map<String, String>}**（javap:
     * {@code protected final java.util.Map<java.lang.String, java.lang.String> textures}）：
     * 字段描述符擦除后一样，但模组 {@code getfield} 之后按 {@code String} 用——
     * 我们存 {@code ResourceLocation} 就会在模组那一侧 {@code ClassCastException}。
     */
    protected final Map<String, String> textures = new LinkedHashMap<>();

    /**
     * 父模型。上游就是这个字段（javap: {@code protected ModelFile parent}），**必须声明**：
     * 模组直接 {@code getfield} 它时，缺字段是 {@code NoSuchFieldError}，与缺方法是同一族。
     */
    protected ModelFile parent;

    protected ModelBuilder(ModelFile modelFile) {
        // 上游 `ModelBuilder<T> extends ModelFile`（javap forge-1.20.1-47.4.28-universal:
        // `public class ModelBuilder<T ...> extends ModelFile`）。我们不继承时，Create 的
        // `paletteStoneBlock$7` 里那句 `checkcast ModelFile`（字节码 `c0 017e`）在运行期被验证器拒：
        // `VerifyError: Type 'ModelBuilder' is not assignable to 'ModelFile'`。
        // **类层级错了比缺成员更难查**：它能编、能加载，只在某个具体调用点炸。
        super(Objects.requireNonNull(modelFile, "modelFile").getLocation());
        this.modelFile = Objects.requireNonNull(modelFile, "modelFile");
    }

    /** 这个构建器在往哪个模型文件里写。 */
    public ModelFile getModel() {
        return modelFile;
    }

    /** 给一个纹理槽位指定纹理位置（{@code "all"}、{@code "particle"} 这类键由模组自己决定）。 */
    public T texture(String key, String texture) {
        textures.put(Objects.requireNonNull(key, "key"), Objects.requireNonNull(texture, "texture"));
        return (T) this;
    }

    /** 同一个槽位，位置按 {@link class_2960} 给（上游两个重载都在，不合并）。 */
    public T texture(String key, class_2960 texture) {
        return texture(key, Objects.requireNonNull(texture, "texture").toString());
    }

    /** 指定父模型（按位置）。 */
    public T parent(class_2960 parent) {
        this.parent = new ModelFile.UncheckedModelFile(Objects.requireNonNull(parent, "parent"));
        return (T) this;
    }

    /** 指定父模型（按 {@link ModelFile}）。 */
    public T parent(ModelFile parent) {
        this.parent = Objects.requireNonNull(parent, "parent");
        return (T) this;
    }

    /** 已经声明的纹理槽位（不可变视图；宿主/工具要读时用这一份）。 */
    public Map<String, String> declaredTextures() {
        return java.util.Collections.unmodifiableMap(textures);
    }

    /** 父模型位置；没指定时为空串（与「指定了但内容为空」不同，后者由 {@link #parent(class_2960)} 拒掉）。 */
    public String declaredParent() {
        return parent == null ? "" : parent.getLocation().toString();
    }
}
