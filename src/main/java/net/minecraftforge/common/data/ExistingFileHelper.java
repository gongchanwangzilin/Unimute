package net.minecraftforge.common.data;

import java.nio.file.Path;
import java.util.Objects;

/**
 * 数据生成期「这个资源存在吗」的查询器（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.data.ExistingFileHelper}）。
 *
 * <p>模组在 {@code GatherDataEvent} 里拿到它、传给 provider，供 provider 在引用别的模组资源时做一致性检查。
 *
 * <p><b>实现范围</b>：类型身份、{@link IResourceType} 与 {@link ResourceType}（{@code ModelProvider} 一族
 * 用它们拼资源路径）、以及「没有资源根」的构造器。上游的 {@code exists(...)}、{@code trackGenerated(...)}
 * 需要一套资源包枚举，我们没有那条链；不声明它们，调用得到 {@code NoSuchMethodError}，而不是一个恒假的
 * {@code exists}——恒假会让模组把自己写对的数据判成缺资源。
 *
 * <p><b>关于 {@code RESOURCE_PACK}</b>：它不是本类的成员。上游那一串引用是
 * {@code PackOutput.Target.RESOURCE_PACK}（原版 {@code net.minecraft.data.PackOutput$Target}，intermediary
 * {@code net.minecraft.class_7784.class_7490}），对我们的树来说是**原版类**，运行时由宿主加载器提供，
 * 不需要垫片，也不许在这里再造一个同名常量——两处各写一份就是下一个「同名不等于同一个」。
 */
public final class ExistingFileHelper {

    /**
     * 一类资源在包里的位置规则：包类型 + 目录前缀 + 后缀。
     *
     * <p>上游用它把 {@code (namespace, path)} 拼成 {@code assets/<ns>/<prefix>/<path><suffix>} 这种形态。
     */
    public interface IResourceType {

        /** 这份资源属于资源包（{@code class_3264.field_14190}）还是数据包（{@code field_14188}）。 */
        net.minecraft.class_3264 getPackType();

        /** 文件后缀（例如 {@code .json}、{@code .png}）。 */
        String getSuffix();

        /** 目录前缀（例如 {@code models/}、{@code textures/}）。 */
        String getPrefix();
    }

    /** 上游 {@code ResourceType}：把「包类型 + 后缀 + 前缀」三件事装成一个不可变值。 */
    public static class ResourceType implements IResourceType {

        final net.minecraft.class_3264 packType;

        final String suffix;

        final String prefix;

        public ResourceType(net.minecraft.class_3264 type, String suffix, String prefix) {
            this.packType = Objects.requireNonNull(type, "type");
            this.suffix = Objects.requireNonNull(suffix, "suffix");
            this.prefix = Objects.requireNonNull(prefix, "prefix");
        }

        @Override
        public net.minecraft.class_3264 getPackType() {
            return packType;
        }

        @Override
        public String getSuffix() {
            return suffix;
        }

        @Override
        public String getPrefix() {
            return prefix;
        }
    }

    /** 数据生成器的输出根（可为空：没有输出端时上游也用空）。 */
    private final Path output;

    public ExistingFileHelper(Path output) {
        this.output = Objects.requireNonNull(output, "output");
    }

    /** 输出根：宿主/工具读这一份，不另存一处。 */
    public Path output() {
        return output;
    }
}
