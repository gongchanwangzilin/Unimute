package net.minecraftforge.fml.config;

import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import java.nio.file.Path;
import java.util.function.Function;

/**
 * 上游 fmlcore 1.20.1-47.4.28 的 {@code ConfigFileTypeHandler}（{@code javap -p} 原文）：
 * <pre>
 * public class ConfigFileTypeHandler
 *   static ConfigFileTypeHandler TOML;
 *   public ConfigFileTypeHandler();
 *   public java.util.function.Function&lt;ModConfig, CommentedFileConfig&gt; reader(java.nio.file.Path);
 *   public void unload(java.nio.file.Path, ModConfig);
 *   public static void backUpConfig(CommentedFileConfig);
 *   public static void backUpConfig(CommentedFileConfig, int);
 * </pre>
 *
 * <p><b>形状先对齐，实体还没有</b>：这一族存在的意义是「按扩展名选一个读取器」，而我们现在一个读取器都没有
 * （{@link ConfigTracker#loadConfigs} 与 {@code ForgeConfigSpec} 的 javadoc 里都写着这一条）。
 * 所以四个成员全部声明齐全、调用即抛，理由写清：
 *
 * <ul>
 *   <li>{@link #reader} 要造出真的 {@code CommentedFileConfig} 并把盘上文件读进来；</li>
 *   <li>{@link #unload} 要关掉那份已加载的句柄，而我们从没打开过；</li>
 *   <li>{@link #backUpConfig} 是「覆盖前把旧文件备份成 {@code .bak}」，它的实参只能由 {@link #reader} 造出来。</li>
 * </ul>
 *
 * <p><b>不返回假值</b>：例如 {@code reader} 返回一个「什么都不读」的函数也能让调用方不崩，但那会让模组拿到
 * 一份全默认的配置却以为是用户的设置——静默错比缺件贵，按本仓既有口径（缺口显式抛，不降级）。
 */
public class ConfigFileTypeHandler {

    /** 上游的 TOML 处理器（包内可见的静态实例，{@code ModConfig} 构造时取它）。 */
    static ConfigFileTypeHandler TOML = new ConfigFileTypeHandler();

    public ConfigFileTypeHandler() {
    }

    /** 上游 {@code reader(Path)}：给定配置目录，返回「把某份 {@link ModConfig} 读成 CommentedFileConfig」的函数。 */
    public Function<ModConfig, CommentedFileConfig> reader(Path configBasePath) {
        throw unsupported("reader(" + configBasePath + ")", "把配置目录下的 TOML 读成 CommentedFileConfig");
    }

    /** 上游 {@code unload(Path, ModConfig)}：卸载时关闭该配置的文件句柄并停止监视。 */
    public void unload(Path configBasePath, ModConfig config) {
        throw unsupported("unload(" + configBasePath + ", " + config.getFileName() + ")", "关闭已加载的配置文件句柄");
    }

    /** 上游 {@code backUpConfig(CommentedFileConfig)}：按默认的备份代数（上游是 5）备份。 */
    public static void backUpConfig(CommentedFileConfig config) {
        throw unsupported("backUpConfig(CommentedFileConfig)", "把已加载的配置文件备份成 .bak（它的实参只能由 reader 造出来）");
    }

    /** 上游 {@code backUpConfig(CommentedFileConfig, int)}：备份代数由调用方给。 */
    public static void backUpConfig(CommentedFileConfig config, int maxBackups) {
        throw unsupported("backUpConfig(CommentedFileConfig, maxBackups=" + maxBackups + ")",
                "把已加载的配置文件备份成 .bak（它的实参只能由 reader 造出来）");
    }

    private static UnsupportedOperationException unsupported(String member, String capability) {
        return new UnsupportedOperationException(
                "ConfigFileTypeHandler." + member + " 需要「" + capability + "」的能力，本加载器还没有配置文件读取器："
                        + "形状按上游全声明（模组才不会链接期失败），实体未实现，不返回假配置");
    }
}
