package net.minecraftforge.client.model.generators;

import net.minecraft.class_7784;
import net.minecraftforge.common.data.ExistingFileHelper;

/**
 * 物品模型提供器（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.model.generators.ItemModelProvider}）。
 *
 * <p>上游 javap 原文：{@code public abstract class ItemModelProvider extends
 * ModelProvider<ItemModelBuilder>}，构造器
 * {@code (PackOutput, String modid, ExistingFileHelper)}。默认目录是 {@code item}，
 * 由父类持有——这里只把泛型参数与目录钉死，别的一律继承。
 */
public abstract class ItemModelProvider extends ModelProvider<ItemModelBuilder> {

    protected ItemModelProvider(class_7784 output, String modid, ExistingFileHelper existingFileHelper) {
        super(output, modid, ITEM_FOLDER, location -> new ItemModelBuilder(location, existingFileHelper),
                existingFileHelper);
    }

    /**
     * 按物品的注册 id 生成「一张贴图」的物品模型（上游 {@code basicItem(Item)}）。
     *
     * <p>字节码逐条对：{@code ForgeRegistries.ITEMS.getKey(item)} 取 id 后转给下面的
     * {@code basicItem(ResourceLocation)}。取不到 id 的物品（没注册）上游会 NPE，我们 {@code requireNonNull}
     * 抛同一类异常，报文里带物品，比「默默生成一个 minecraft:air 的模型」好查。
     */
    public ItemModelBuilder basicItem(net.minecraft.class_1792 item) {
        return basicItem(java.util.Objects.requireNonNull(
                net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(item), "物品没有注册 id: " + item));
    }

    /**
     * 按 id 生成「一张贴图」的物品模型（上游 {@code basicItem(ResourceLocation)}）。
     *
     * <p>上游链：{@code getBuilder(id.toString()).parent(new UncheckedModelFile("item/generated"))
     * .texture("layer0", new ResourceLocation(id.getNamespace(), ITEM_FOLDER + "/" + id.getPath()))}。
     * 这里逐环节照抄——{@code getBuilder} 是本类父类那条真实的构建器工厂，不造假值。
     */
    public ItemModelBuilder basicItem(net.minecraft.class_2960 item) {
        java.util.Objects.requireNonNull(item, "item");
        return getBuilder(item.toString())
                .parent(new ModelFile.UncheckedModelFile("item/generated"))
                .texture("layer0", new net.minecraft.class_2960(item.method_12836(), ITEM_FOLDER + "/" + item.method_12832()));
    }
}
