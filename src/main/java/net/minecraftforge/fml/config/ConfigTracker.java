package net.minecraftforge.fml.config;

import java.nio.file.Path;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 上游 fmlcore 1.20.1-47.4.28 的 {@code ConfigTracker}（{@code javap -p} 原文）：
 * <pre>
 * public class ConfigTracker
 *   static final org.slf4j.Marker CONFIG;
 *   public static final ConfigTracker INSTANCE;
 *   void trackConfig(ModConfig);
 *   public void loadConfigs(ModConfig$Type, java.nio.file.Path);
 *   public void unloadConfigs(ModConfig$Type, java.nio.file.Path);
 *   public void loadDefaultServerConfigs();
 *   public java.lang.String getConfigFileName(java.lang.String, ModConfig$Type);
 *   public java.util.Map&lt;ModConfig$Type, java.util.Set&lt;ModConfig&gt;&gt; configSets();
 *   public java.util.concurrent.ConcurrentHashMap&lt;java.lang.String, ModConfig&gt; fileMap();
 * </pre>
 *
 * <p><b>为什么这个类必须先有形状</b>：它是配置这一族里唯一被上游当作「全局账本」的入口，
 * {@code ModConfig} 构造出来就要在这里挂上。少了它，模组侧
 * {@code ConfigTracker.INSTANCE.fileMap()} 这类调用是链接期 {@code NoClassDefFoundError}——
 * 报错指向模组，真因在我们这边。
 *
 * <p><b>分成两半</b>，分界线是「答得出真值吗」：
 *
 * <ul>
 *   <li><b>记账（真值）</b>：{@link #trackConfig}、{@link #getConfigFileName}、{@link #configSets()}、
 *       {@link #fileMap()}——登记过的配置、文件名、按类型分组的集合都是我们手上真实的数据。</li>
 *   <li><b>落盘（还答不了）</b>：{@link #loadConfigs}、{@link #unloadConfigs}、
 *       {@link #loadDefaultServerConfigs}——这三条都是「把 TOML 读进内存 / 关掉文件句柄」，
 *       我们还没有配置文件读取器。调用即 {@code UnsupportedOperationException} 并说明原因，
 *       不返回空表冒充「没有配置」：空表会让调用方以为「文件里什么都没有」，那是假值。</li>
 * </ul>
 */
public class ConfigTracker {

    /** 上游的全局实例：{@code ModConfig} 一构造就挂到这里。 */
    public static final ConfigTracker INSTANCE = new ConfigTracker();

    private final ConcurrentHashMap<String, ModConfig> fileMap = new ConcurrentHashMap<>();

    private final Map<ModConfig.Type, Set<ModConfig>> configSets;

    private ConfigTracker() {
        Map<ModConfig.Type, Set<ModConfig>> sets = new EnumMap<>(ModConfig.Type.class);
        for (ModConfig.Type type : ModConfig.Type.values()) {
            sets.put(type, Collections.newSetFromMap(new ConcurrentHashMap<>()));
        }
        this.configSets = Collections.unmodifiableMap(sets);
    }

    /**
     * 上游 {@code trackConfig(ModConfig)}（包内可见）：把一份配置登记进账本。
     *
     * <p>同一个文件名被登记两次是**上游允许**的形态（同一份 {@code .toml} 被不同类型的 spec 共用时），
     * 所以这里按文件名覆盖，并把新的一份也放进它那个类型的集合里——两个集合各自按 {@code Type} 独立，
     * 不互相删。真正会撞的是「同名文件 + 同类型」，那在上游也是同一个位置，不留两份记录。
     */
    void trackConfig(ModConfig config) {
        fileMap.put(config.getFileName(), config);
        Set<ModConfig> forType = configSets.get(config.getType());
        forType.add(config);
    }

    /** 上游 {@code loadConfigs(Type, Path)}：把该类型下的每个文件读进内存并应用 spec。还没有读取器。 */
    public void loadConfigs(ModConfig.Type type, Path configBasePath) {
        throw unsupported("loadConfigs(type=" + type + ", " + configBasePath + ")", "把 TOML 读进 CommentedConfig");
    }

    /** 上游 {@code unloadConfigs(Type, Path)}：关闭该类型下已加载的文件句柄。没有加载过就没有可关的。 */
    public void unloadConfigs(ModConfig.Type type, Path configBasePath) {
        throw unsupported("unloadConfigs(type=" + type + ", " + configBasePath + ")", "关闭已加载的配置文件句柄");
    }

    /** 上游 {@code loadDefaultServerConfigs()}：把 SERVER 类型的配置按默认值加载一遍。同 {@link #loadConfigs}。 */
    public void loadDefaultServerConfigs() {
        throw unsupported("loadDefaultServerConfigs()", "按默认值加载 SERVER 类型配置");
    }

    /**
     * 上游 {@code getConfigFileName(String modId, ModConfig$Type)}：{@code <modId>-<type 后缀>.toml}。
     *
     * <p>这是纯计算，答得出真值：它只是把 {@link ModConfig.Type#extension()} 拼进文件名，
     * 和 {@code ModConfig} 构造器里缺省文件名走的是同一条规则。
     */
    public String getConfigFileName(String modId, ModConfig.Type type) {
        if (modId == null || modId.isBlank()) {
            throw new IllegalArgumentException("配置文件名要模组 id，给的是空");
        }
        if (type == null) {
            throw new IllegalArgumentException("配置文件名要类型（COMMON/CLIENT/SERVER），给的是 null");
        }
        return modId + "-" + type.extension() + ".toml";
    }

    /** 上游 {@code configSets()}：按类型分组的已登记配置，只读视图。 */
    public Map<ModConfig.Type, Set<ModConfig>> configSets() {
        return configSets;
    }

    /** 上游 {@code fileMap()}：文件名 → 配置。 */
    public ConcurrentHashMap<String, ModConfig> fileMap() {
        return fileMap;
    }

    /** 本仓里尚未实现的成员统一走这里，理由里点名是哪一段能力缺。 */
    private static UnsupportedOperationException unsupported(String member, String capability) {
        return new UnsupportedOperationException(
                "ConfigTracker." + member + " 需要「" + capability + "」的能力，本加载器还没有配置文件读取器："
                        + "登记与文件名这一半是真实的，读盘/落盘那一半未实现，不返回空表冒充「没有配置」");
    }

    /** 给测试与诊断用：当前登记了几种类型、共几份配置。 */
    public String describe() {
        StringBuilder text = new StringBuilder("configs tracked=").append(fileMap.size());
        for (ModConfig.Type type : EnumSet.allOf(ModConfig.Type.class)) {
            text.append(' ').append(type.extension()).append('=').append(configSets.get(type).size());
        }
        return text.toString();
    }
}
