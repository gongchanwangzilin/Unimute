package net.minecraftforge.client.model.generators;

import java.util.Objects;

/**
 * 一个「已配置的模型」（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.model.generators.ConfiguredModel}）。
 *
 * <p>模组用它拼方块状态：{@code ConfiguredModel.builder().modelFile(f).rotationY(90).build()}。
 * 上游的 {@code builder()} 返回一个 {@code Builder}，{@code build()} 返回 {@code ConfiguredModel[]}。
 *
 * <p><b>实现范围</b>：{@code modelFile}/{@code rotationX}/{@code rotationY}/{@code uvLock}/{@code build}
 * 六个成员——它们只记录参数并产出一个数组，**不写文件、不碰资源**（我们没有数据生成器的输出端）。
 * 未实现的上游成员（{@code rotationX} 之外的 weight 那一套等）不声明，调用即 {@code NoSuchMethodError}。
 */
public class ConfiguredModel {

    public final ModelFile model;
    public final int rotationX;
    public final int rotationY;
    public final boolean uvLock;

    private ConfiguredModel(ModelFile model, int rotationX, int rotationY, boolean uvLock) {
        this.model = model;
        this.rotationX = rotationX;
        this.rotationY = rotationY;
        this.uvLock = uvLock;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** 上游的链式建造器：每个方法都返回自己，{@code build()} 产出一个元素的数组。 */
    public static class Builder {

        private ModelFile modelFile;
        private int rotationX;
        private int rotationY;
        private boolean uvLock;

        public Builder modelFile(ModelFile modelFile) {
            this.modelFile = Objects.requireNonNull(modelFile, "modelFile");
            return this;
        }

        public Builder rotationX(int rotationX) {
            this.rotationX = rotationX;
            return this;
        }

        public Builder rotationY(int rotationY) {
            this.rotationY = rotationY;
            return this;
        }

        public Builder uvLock(boolean uvLock) {
            this.uvLock = uvLock;
            return this;
        }

        /** 没有模型文件就抛：产出一个「没有模型」的配置等于让方块渲染成空气，而日志上什么都没有。 */
        public ConfiguredModel[] build() {
            if (modelFile == null) {
                throw new IllegalStateException("ConfiguredModel.builder() 没有 modelFile 就 build()："
                        + "产出一个没有模型的方块状态，会让方块渲染成空气");
            }
            return new ConfiguredModel[] {new ConfiguredModel(modelFile, rotationX, rotationY, uvLock)};
        }
    }
}
