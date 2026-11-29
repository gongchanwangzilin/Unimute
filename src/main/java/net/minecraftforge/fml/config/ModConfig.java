package net.minecraftforge.fml.config;

import com.electronwill.nightconfig.core.CommentedConfig;

import net.minecraftforge.fml.ModContainer;

/**
 * 上游 fmlcore 1.20.1-47.4.28 的 {@code ModConfig}（{@code javap -p} 原文）：两个构造器
 * {@code (Type, IConfigSpec<?>, ModContainer)}、{@code (Type, IConfigSpec<?>, ModContainer, String)}，
 * 访问器 {@code getType/getFileName/getSpec/getModId/getConfigData/save/getFullPath/acceptSyncedConfig/getHandler}。
 *
 * <p><b>已实现</b>：两个构造器（文件名缺省时按上游 {@code defaultConfigName} 的规则拼
 * {@code <modId>-<type 后缀>.toml}）、{@link #getType()}、{@link #getFileName()}、{@link #getModId()}。
 *
 * <p><b>未实现</b>（调用即 {@code UnsupportedOperationException} 并说明原因，不返回假值）：
 * {@code getSpec()}、{@code getConfigData()}、{@code save()}、{@code getFullPath()}、
 * {@code acceptSyncedConfig(byte[])}、{@code getHandler()}——这一族的实体是「把 TOML 读进内存、改完写回盘」，
 * 属于配置落盘能力，还没有。现在登记一个 {@code ModConfig} 是**真记账**（模组 id、类型、文件名都在，
 * 可从 {@code ModContainer#getConfigs()} 读回），只是没有读者会因此拿到假配置。
 *
 * <p>{@link #getSpec()} 之所以也抛：它的返回类型带 {@code IConfigSpec} 的类型参数，而 spec 由模组自己传进来
 * （{@code registerConfig} 的实参）。要把它原样还回去是可行的，但那样会让调用方以为「SPEC 已就绪」；
 * 我们宁可在这一步就停住，等配置实体真的存在。
 */
public class ModConfig {

    /** 上游 {@code ModConfig$Type}：常量顺序 {@code COMMON, CLIENT, SERVER}，{@code extension()} 给文件后缀。 */
    public enum Type {
        COMMON("common"),
        CLIENT("client"),
        SERVER("server");

        private final String extension;

        Type(String extension) {
            this.extension = extension;
        }

        public String extension() {
            return extension;
        }
    }

    private final Type type;
    private final IConfigSpec<?> spec;
    private final String fileName;
    private final ModContainer container;

    public ModConfig(Type type, IConfigSpec<?> spec, ModContainer container) {
        this(type, spec, container, defaultConfigName(type, container.getModId()));
    }

    public ModConfig(Type type, IConfigSpec<?> spec, ModContainer container, String fileName) {
        this.type = type;
        this.spec = spec;
        this.container = container;
        this.fileName = fileName;
    }

    /** 上游 {@code defaultConfigName} 的规则：{@code <modId>-<type 后缀>.toml}。 */
    private static String defaultConfigName(Type type, String modId) {
        return modId + "-" + type.extension() + ".toml";
    }

    public Type getType() {
        return type;
    }

    public String getFileName() {
        return fileName;
    }

    public IConfigSpec<?> getSpec() {
        throw new UnsupportedOperationException(
                "ModConfig.getSpec 还没有配置实体可交（fileName=" + fileName + "，type=" + type
                        + "，spec 的类型是 " + spec.getClass().getName()
                        + "）；配置落盘能力未实现，不返回假 spec");
    }

    public String getModId() {
        return container.getModId();
    }

    public CommentedConfig getConfigData() {
        throw new UnsupportedOperationException(
                "ModConfig.getConfigData 需要把 " + fileName + " 读进 nightconfig 的 CommentedConfig，本加载器尚未实现");
    }

    public void save() {
        throw new UnsupportedOperationException(
                "ModConfig.save 需要回写 " + fileName + "，本加载器尚未实现配置落盘");
    }
}
