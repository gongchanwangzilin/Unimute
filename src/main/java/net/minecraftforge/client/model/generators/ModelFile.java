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

    /** 已经确认存在的模型文件（上游的 {@code exists()} 由 {@code ExistingFileHelper} 回答，我们没有那套校验）。 */
    public static class ExistingModelFile extends ModelFile {

        public ExistingModelFile(class_2960 location) {
            super(location);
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
