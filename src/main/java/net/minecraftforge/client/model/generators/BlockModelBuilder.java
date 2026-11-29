package net.minecraftforge.client.model.generators;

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
}
