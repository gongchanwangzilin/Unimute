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
 * <p><b>已实现</b>（答真值）：{@link #getSpec()} 返回模组自己传进来的那份 spec——它就是 spec 的所有者，
 * 原样还回去是事实，不是猜测；{@link #getHandler()} 返回 TOML 处理器（与上游构造器里选的同一个）。
 *
 * <p><b>未实现</b>（调用即 {@code UnsupportedOperationException} 并说明原因，不返回假值）：
 * {@code getConfigData()}、{@code save()}、{@code getFullPath()}、{@code acceptSyncedConfig(byte[])}、
 * {@code fireEvent(IConfigEvent)}——这一族的实体是「把 TOML 读进内存、改完写回盘、把事件发到模组总线」，
 * 属于配置落盘能力，还没有。现在登记一个 {@code ModConfig} 是**真记账**（模组 id、类型、文件名都在，
 * 可从 {@code ModContainer#getConfigs()} 与 {@link ConfigTracker#fileMap()} 读回），只是没有读者会因此拿到假配置。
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

    private final ConfigFileTypeHandler configHandler;

    public ModConfig(Type type, IConfigSpec<?> spec, ModContainer container) {
        this(type, spec, container, defaultConfigName(type, container.getModId()));
    }

    public ModConfig(Type type, IConfigSpec<?> spec, ModContainer container, String fileName) {
        this.type = type;
        this.spec = spec;
        this.container = container;
        this.fileName = fileName;
        this.configHandler = ConfigFileTypeHandler.TOML;
        ConfigTracker.INSTANCE.trackConfig(this);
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

    @SuppressWarnings("unchecked")
    public <T extends IConfigSpec<T>> IConfigSpec<T> getSpec() {
        return (IConfigSpec<T>) spec;
    }

    public String getModId() {
        return container.getModId();
    }

    public CommentedConfig getConfigData() {
        throw new UnsupportedOperationException(
                "ModConfig.getConfigData 需要把 " + fileName + " 读进 nightconfig 的 CommentedConfig，本加载器尚未实现");
    }

    /** 上游 {@code getHandler()}：这份配置用的文件处理器（TOML）。 */
    public ConfigFileTypeHandler getHandler() {
        return configHandler;
    }

    /** 上游包内可见的 {@code setConfigData(CommentedConfig)}：由读取器在加载完成后回填。还没有读取器。 */
    void setConfigData(CommentedConfig configData) {
        throw new UnsupportedOperationException(
                "ModConfig.setConfigData(" + fileName + ") 只由配置读取器在加载完成后调用，本加载器还没有读取器");
    }

    /** 上游包内可见的 {@code fireEvent(IConfigEvent)}：把配置生命周期事件发到该模组的事件总线。 */
    void fireEvent(IConfigEvent event) {
        throw new UnsupportedOperationException(
                "ModConfig.fireEvent(" + event.getClass().getName() + ") 需要把事件发到模组自己的事件总线，"
                        + "本加载器还没有配置生命周期事件派发（" + fileName + "）");
    }

    /** 上游 {@code getFullPath()}：配置文件在配置目录下的完整路径。我们没有配置目录。 */
    public java.nio.file.Path getFullPath() {
        throw new UnsupportedOperationException(
                "ModConfig.getFullPath 需要配置目录（上游取 FMLPaths.CONFIGDIR），本加载器还没有配置目录概念（"
                        + fileName + "）");
    }

    /** 上游 {@code acceptSyncedConfig(byte[])}：服务端同步过来的配置字节。没有配置实体就无从应用。 */
    public void acceptSyncedConfig(byte[] contents) {
        throw new UnsupportedOperationException(
                "ModConfig.acceptSyncedConfig(" + (contents == null ? "null" : contents.length + " 字节")
                        + ") 需要先把同步字节解成配置实体，本加载器还没有配置读取器（" + fileName + "）");
    }

    public void save() {
        throw new UnsupportedOperationException(
                "ModConfig.save 需要回写 " + fileName + "，本加载器尚未实现配置落盘");
    }
}
