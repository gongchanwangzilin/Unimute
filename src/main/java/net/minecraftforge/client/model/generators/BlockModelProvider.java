package net.minecraftforge.client.model.generators;

import java.util.Objects;
import net.minecraft.class_2960;
import net.minecraft.class_7784;
import net.minecraftforge.common.data.ExistingFileHelper;

/**
 * 方块模型提供器（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.model.generators.BlockModelProvider}）。
 *
 * <p>上游 javap 原文：{@code public abstract class BlockModelProvider extends
 * ModelProvider<BlockModelBuilder>}，构造器
 * {@code (PackOutput, String modid, ExistingFileHelper)}。这里照抄这条继承关系：
 * 模组子类（如 Create 的 {@code CreateBlockModelProvider}）只实现 {@code registerModels()}，
 * 其余成员全部继承自 {@link ModelProvider}——我们若写成并列的独立类，模组字节里属主为
 * {@code ModelProvider} 的调用点就会 {@code NoClassDefFoundError}。
 *
 * <p>本类只补上游在这一层多出来的那一件事：按位置取一个「已存在」的模型文件引用。
 */
public abstract class BlockModelProvider extends ModelProvider<BlockModelBuilder> {

    protected BlockModelProvider(class_7784 output, String modid, ExistingFileHelper existingFileHelper) {
        super(output, modid, BLOCK_FOLDER, location -> new BlockModelBuilder(location, existingFileHelper),
                existingFileHelper);
    }

    /** 引用一个已存在的模型文件（不检查存在性：我们还没有资源枚举，检查不了就不假装检查过）。 */
    public ModelFile.ExistingModelFile getExistingFile(class_2960 location) {
        return new ModelFile.ExistingModelFile(Objects.requireNonNull(location, "location"), existingFileHelper);
    }
}
