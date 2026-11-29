package net.minecraftforge.client.model.generators;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.class_2960;

/**
 * 生成方块模型的数据提供器骨架（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.model.generators.BlockModelProvider}）。
 *
 * <p>模组在数据生成里最常写的三行都在这里：{@code withExistingParent(name, parent)}、
 * {@code cubeAll(name, texture)}、{@code getExistingFile(location)}。
 *
 * <p><b>与上游的差异</b>：上游它是 {@code ModelProvider} 的子类（那需要 {@code DataGenerator} 与
 * {@code ExistingFileHelper} 两条链）。我们没有数据生成的输出端，所以这里**不声明父类**，
 * 只提供上面三个成员：它们把声明收进 {@link #declaredModels()}，不写文件。
 * 用到上游其余成员（{@code registerModels()}、{@code run(...)}）的模组会得到 {@code NoSuchMethodError}。
 */
public class BlockModelProvider {

    private final Map<String, ModelBuilder<?>> models = new LinkedHashMap<>();

    /** 一个引用已有父模型的方块模型（{@code name} 是模型 id 的 path）。 */
    public ModelBuilder<?> withExistingParent(String name, class_2960 parent) {
        Objects.requireNonNull(parent, "parent");
        BlockModelBuilder builder = new BlockModelBuilder(
                new ModelFile.UncheckedModelFile(idOf(name)));
        builder.parent(parent);
        models.put(name, builder);
        return builder;
    }

    /** 六个面同一张纹理的方块模型。 */
    public ModelBuilder<?> cubeAll(String name, class_2960 texture) {
        Objects.requireNonNull(texture, "texture");
        BlockModelBuilder builder = new BlockModelBuilder(
                new ModelFile.UncheckedModelFile(idOf(name)));
        builder.parent(new class_2960("minecraft:block/cube_all"));
        builder.texture("all", texture);
        models.put(name, builder);
        return builder;
    }

    /** 引用一个已存在的模型文件（不检查存在性：我们还没有资源枚举，检查不了就不假装检查过）。 */
    public ModelFile.ExistingModelFile getExistingFile(class_2960 location) {
        return new ModelFile.ExistingModelFile(Objects.requireNonNull(location, "location"));
    }

    /** 本 provider 声明过的模型（不可变视图）：以后接上输出端时读这一份，不另存一处。 */
    public Map<String, ModelBuilder<?>> declaredModels() {
        return java.util.Collections.unmodifiableMap(models);
    }

    /**
     * 模组给的模型名可能是裸 path，也可能是带命名空间的 id：带 {@code :} 的原样当 id，
     * 裸 path 按上游语义挂到 {@code minecraft} 命名空间下（上游就是 {@code new ResourceLocation(name)}）。
     */
    private static class_2960 idOf(String name) {
        Objects.requireNonNull(name, "name");
        return new class_2960(name.contains(":") ? name : "minecraft:" + name);
    }
}
