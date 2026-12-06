package net.minecraftforge.client.model.generators;

import java.util.Objects;
import net.minecraft.class_2960;

/**
 * 一个模型文件的引用（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.model.generators.ModelFile}）。
 *
 * <p>模组在数据生成里到处传它：{@code new ModelFile.UncheckedModelFile("create:block/foo")} 或
 * {@code models().withExistingParent(...)} 的返回值。真机上 Create 的入口点就是因为缺这个类型而
 * {@code MOD_CLASS_UNRESOLVED}——它在模组字节码的描述符里，与「是否真的生成数据」无关。
 *
 * <p>上游形状：抽象类，唯一的实现成员是 {@code getLocation(): ResourceLocation}；子类
 * {@code ExistingModelFile}（已验证存在，带 {@code exists()}）与 {@code UncheckedModelFile}（不检查存在性）。
 * 这里按同一形状实现：位置是构造时给的那个 id，没有「凭空造一个 id」的分支。
 */
public abstract class ModelFile {

    protected class_2960 location;

    protected ModelFile(class_2960 location) {
        this.location = Objects.requireNonNull(location, "location");
    }

    /** 这个模型在资源里的位置。 */
    public class_2960 getLocation() {
        return location;
    }

    /**
     * 已经确认存在的模型文件：构造器收一个 {@code ExistingFileHelper}，上游 {@code exists()} 就是问它。
     *
     * <p>形参照抄上游 {@code (ResourceLocation, ExistingFileHelper)}，helper 原样存下来——
     * 我们的 {@code exists()} 目前还不问它（那需要数据生成产物树，本仓没有输出端），
     * 但**不能把入参丢掉**：丢了之后 {@code exists()} 永远只能靠猜。
     */
    public static class ExistingModelFile extends ModelFile {

        private final net.minecraftforge.common.data.ExistingFileHelper existingHelper;

        public ExistingModelFile(class_2960 location,
                net.minecraftforge.common.data.ExistingFileHelper existingFileHelper) {
            super(location);
            this.existingHelper = java.util.Objects.requireNonNull(existingFileHelper, "existingFileHelper");
        }

        /** 上游用它回答「这个文件在不在」的那个校验器。 */
        public net.minecraftforge.common.data.ExistingFileHelper existingHelper() {
            return existingHelper;
        }
    }

    /** 不检查存在性的模型文件：模组用它引用「运行时一定有」的模型（原版的、或别的模组生成的）。 */
    public static class UncheckedModelFile extends ModelFile {

        public UncheckedModelFile(String location) {
            this(new class_2960(location));
        }

        public UncheckedModelFile(class_2960 location) {
            super(location);
        }
    }
}
