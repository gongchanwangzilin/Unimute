package net.minecraftforge.client.model.generators;

import java.util.concurrent.CompletableFuture;
import java.util.Objects;
import net.minecraft.class_2405;
import net.minecraft.class_7403;
import net.minecraft.class_7784;
import net.minecraftforge.common.data.ExistingFileHelper;

/**
 * 方块状态提供器（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.model.generators.BlockStateProvider}）。
 *
 * <p>上游 javap 原文：{@code public abstract class BlockStateProvider implements
 * net.minecraft.data.DataProvider}，构造器 {@code (PackOutput, String modid, ExistingFileHelper)}，
 * 抽象成员只有 {@code protected abstract void registerStatesAndModels()}。
 *
 * <p><b>实现范围</b>：类身份、构造器、那条抽象钩子，以及 {@code run} 的明确拒绝。
 * 上游这一层的构建器方法（{@code simpleBlock}/{@code horizontalBlock}/{@code getVariantBuilder}
 * 那一簇）没有声明——我们没有数据生成的输出端，声明了也只是把声明收进内存再丢掉，
 * 那比缺席更糟：模组会以为自己登记成功了。用到它们的模组得到 {@code NoSuchMethodError}（明确）。
 */
public abstract class BlockStateProvider implements class_2405 {

    /** 「这一族我们没实现」的码：与 {@link ModelProvider#DATAGEN_UNSUPPORTED} 同一个事实。 */
    public static final String DATAGEN_UNSUPPORTED = ModelProvider.DATAGEN_UNSUPPORTED;

    protected final class_7784 output;

    protected final String modid;

    public final ExistingFileHelper existingFileHelper;

    protected BlockStateProvider(class_7784 output, String modid, ExistingFileHelper existingFileHelper) {
        this.output = Objects.requireNonNull(output, "output");
        this.modid = Objects.requireNonNull(modid, "modid");
        this.existingFileHelper = Objects.requireNonNull(existingFileHelper, "existingFileHelper");
    }

    /** 子类在这里声明方块状态；本类不调用它（数据生成不是我们的链路）。 */
    protected abstract void registerStatesAndModels();

    /**
     * 数据生成的入口：上游在这里把整批 json 写出去。
     *
     * @throws UnsupportedOperationException 我们没有数据生成的输出端（{@link #DATAGEN_UNSUPPORTED}）
     */
    @Override
    public CompletableFuture<?> method_10319(class_7403 cache) {
        throw new UnsupportedOperationException(DATAGEN_UNSUPPORTED + ": " + method_10321()
                + " 不写文件——本加载器没有数据生成的输出端；这条调用不该被走到（数据生成不在启动链路上）");
    }

    /** 数据生成器报表里用的名字：模组 + 状态提供器，与上游同一套来源。 */
    @Override
    public String method_10321() {
        return modid + " block states";
    }
}
