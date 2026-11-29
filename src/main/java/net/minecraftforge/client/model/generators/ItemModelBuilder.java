package net.minecraftforge.client.model.generators;

/**
 * 物品模型构建器（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.model.generators.ItemModelBuilder}）。
 *
 * <p>上游在父类之上加了 {@code override()} 那一簇（物品模型的条件覆盖）。我们没有那条输出链，
 * 所以只声明类身份与构造器；{@code override(...)} 那族不声明，调用得到 {@code NoSuchMethodError}。
 */
public class ItemModelBuilder extends ModelBuilder<ItemModelBuilder> {

    public ItemModelBuilder(ModelFile modelFile) {
        super(modelFile);
    }
}
