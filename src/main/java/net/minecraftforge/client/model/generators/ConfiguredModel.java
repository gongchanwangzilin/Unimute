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

    /**
     * 绕 Y 轴四个朝向（0/90/180/270）各来一个模型，权重取上游 {@code DEFAULT_WEIGHT = 1}。
     *
     * <p>上游三参版本是四参 {@code allYRotations(model, rotationX, uvLock, 1)} 的转发（字节码
     * {@code iconst_1} + {@code invokestatic}）；我们没有 {@code weight} 字段（零引用成员），
     * 所以直接按四个朝向造出来——产出的四个模型与上游逐字段相同：同一个 {@code model}、
     * 同一个 {@code rotationX}、{@code rotationY} 依次 0/90/180/270、同一个 {@code uvLock}。
     */
    public static ConfiguredModel[] allYRotations(ModelFile model, int rotationX, boolean uvLock) {
        Objects.requireNonNull(model, "model");
        return new ConfiguredModel[] {
            new ConfiguredModel(model, rotationX, 0, uvLock),
            new ConfiguredModel(model, rotationX, 90, uvLock),
            new ConfiguredModel(model, rotationX, 180, uvLock),
            new ConfiguredModel(model, rotationX, 270, uvLock)
        };
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * 上游的另一个入口：{@code ConfiguredModel.builder(MultiPartBlockStateBuilder)}。
     *
     * <p>多段方块状态里，这些模型要落到 {@code part()} 开出的那一段上——所以这个建造器记着宿主，
     * {@link Builder#addModel()} 才有地方可挂。{@code builder()} 那个无参入口仍然造独立模型
     * （{@code build()} 交数组），两者不互相顶替。
     */
    public static Builder builder(MultiPartBlockStateBuilder multipart) {
        return new Builder(Objects.requireNonNull(multipart, "multipart"));
    }

    /** 上游的链式建造器：每个方法都返回自己，{@code build()} 产出一个元素的数组。 */
    public static class Builder {

        /** 多段方块状态的宿主：非空时 {@link #addModel()} 才有落点。 */
        private final MultiPartBlockStateBuilder multipart;

        private ModelFile modelFile;
        private int rotationX;
        private int rotationY;
        private boolean uvLock;
        private ConfiguredModel lastBuilt;

        /** 独立模型的建造器（{@code ConfiguredModel.builder()} 那条路）。 */
        public Builder() {
            this.multipart = null;
        }

        Builder(MultiPartBlockStateBuilder multipart) {
            this.multipart = multipart;
        }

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

        /**
         * 上游 {@code ConfiguredModel.Builder#addModel()}：把当前配好的模型挂到 {@code part()} 开出的那一段上。
         *
         * <p>返回类型在模组字节码里是擦除后的 {@code Object}（{@code addModel()Ljava/lang/Object;}），
         * 紧接着一条 {@code checkcast PartBuilder}——所以这里交回去的**必须**是那一段本身，
         * 交一个别的东西会在模组侧抛 {@code ClassCastException}。
         */
        public Object addModel() {
            if (multipart == null) {
                throw new IllegalStateException(
                        "ConfiguredModel.Builder.addModel()：这个建造器不是 MultiPartBlockStateBuilder.part() 开的，"
                                + "没有可落定的那一段（独立模型请用 build()）");
            }
            ConfiguredModel built = single();
            this.lastBuilt = built;
            return multipart.attachModel(built);
        }

        /**
         * 上游 {@code buildLast()}：回看刚由 {@link #addModel()} 落定的那一个模型。
         *
         * @throws IllegalStateException 还没落定过——返回 null 会让调用方在下一句才炸，且看不出是哪一步
         */
        public ConfiguredModel buildLast() {
            if (lastBuilt == null) {
                throw new IllegalStateException("ConfiguredModel.Builder.buildLast()：之前没有 addModel()，没有可回看的模型");
            }
            return lastBuilt;
        }

        /** 当前参数的单一模型；没有模型文件就抛（与 {@link #build()} 同一条判据）。 */
        private ConfiguredModel single() {
            if (modelFile == null) {
                throw new IllegalStateException("ConfiguredModel.Builder 没有 modelFile 就落定："
                        + "产出一个没有模型的方块状态，会让方块渲染成空气");
            }
            return new ConfiguredModel(modelFile, rotationX, rotationY, uvLock);
        }

        /** 没有模型文件就抛：产出一个「没有模型」的配置等于让方块渲染成空气，而日志上什么都没有。 */
        public ConfiguredModel[] build() {
            if (modelFile == null) {
                throw new IllegalStateException("ConfiguredModel.builder() 没有 modelFile 就 build()："
                        + "产出一个没有模型的方块状态，会让方块渲染成空气");
            }
            return new ConfiguredModel[] {single()};
        }
    }
}
