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
}
