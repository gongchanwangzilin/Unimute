package net.minecraftforge.client.model.generators;

import net.minecraft.class_2960;

/**
 * 方块模型构建器（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.model.generators.BlockModelBuilder}）。
 *
 * <p>上游只比父类多了 {@code element()} 那一簇（元素/面/UV 的结构化建造）。我们没有那条输出链，
 * 所以这里只声明类身份与构造器：模组把它当 {@link ModelBuilder} 用时一切照旧，
 * 用到 {@code element()} 时会得到 {@code NoSuchMethodError}（明确），不是静默丢弃。
 */
public class BlockModelBuilder extends ModelBuilder<BlockModelBuilder> {

    public BlockModelBuilder(ModelFile modelFile) {
        super(modelFile);
    }

    /**
     * 上游的构造器形状：{@code (ResourceLocation, ExistingFileHelper)}。
     *
     * <p>模组子类会按这个形状调 {@code super(...)}，所以它必须存在；位置直接当模型位置，
     * 与上游「{@code ModelBuilder} 自己就是它写出位置的那个 {@code ModelFile}」一致。
     */
    public BlockModelBuilder(class_2960 location, net.minecraftforge.common.data.ExistingFileHelper existingFileHelper) {
        this(new ModelFile.UncheckedModelFile(location));
    }
}
