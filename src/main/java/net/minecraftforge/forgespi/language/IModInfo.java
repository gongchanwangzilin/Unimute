package net.minecraftforge.forgespi.language;

/**
 * 模组元数据（Forge 1.20.1 的 {@code net.minecraftforge.forgespi.language.IModInfo}）。
 *
 * <p><b>上游原文</b>（{@code forgespi-7.1.5.jar}，{@code javap -p} 摘录；7.0.1 与 8.0.0 的成员表逐条相同）：
 * <pre>
 * public interface net.minecraftforge.forgespi.language.IModInfo {
 *   public static final org.apache.maven.artifact.versioning.VersionRange UNBOUNDED;
 *   public abstract net.minecraftforge.forgespi.language.IModFileInfo getOwningFile();
 *   public abstract java.lang.String getModId();
 *   public abstract java.lang.String getDisplayName();
 *   public abstract java.lang.String getDescription();
 *   public abstract org.apache.maven.artifact.versioning.ArtifactVersion getVersion();
 *   public abstract java.util.List&lt;? extends IModInfo$ModVersion&gt; getDependencies();
 *   public abstract java.util.List&lt;? extends ForgeFeature$Bound&gt; getForgeFeatures();
 *   public abstract java.lang.String getNamespace();
 *   public abstract java.util.Map&lt;java.lang.String, java.lang.Object&gt; getModProperties();
 *   public abstract java.util.Optional&lt;java.net.URL&gt; getUpdateURL();
 *   public abstract java.util.Optional&lt;java.net.URL&gt; getModURL();
 *   public abstract java.util.Optional&lt;java.lang.String&gt; getLogoFile();
 *   public abstract boolean getLogoBlur();
 *   public abstract net.minecraftforge.forgespi.language.IConfigurable getConfig();
 * }
 * </pre>
 *
 * <p><b>已实现</b>：{@link #getModId()}——它是唯一一个我们真的答得出的问题（容器按 id 建，见
 * {@code dev.unimute.host.shims.ForgeModContainers}），也是 {@code ConfigScreenHandler#getScreenFactoryFor}
 * 唯一要读的那个。
 *
 * <p><b>未实现</b>：其余十二条。它们不在本接口里声明，调用即 {@code NoSuchMethodError}，**不返回假值**。
 * 理由逐条说清：{@code getOwningFile}/{@code getConfig}/{@code getDependencies}/{@code getForgeFeatures}
 * 要 {@code IModFileInfo}、{@code IConfigurable}、{@code ModVersion} —— 这些类型牵出 maven-artifact 的
 * {@code VersionRange}，属于我们还没建的那一族；{@code getVersion} 要同一份 {@code ArtifactVersion}；
 * {@code getUpdateURL}/{@code getModURL}/{@code getLogoFile}/{@code getLogoBlur}/{@code getDescription}
 * 是展示用的元数据，我们的声明表（{@code contracts/version-identity.json}）答的是「我们是哪个版本」，
 * 不是「这个模组想显示什么」。这些是记在台账里的我方债，不是「上游没有」。
 */
public interface IModInfo {

    /** 模组 id：上游小写、允许 {@code -} 与 {@code _}，是我们的容器身份也是配置文件名的一半。 */
    String getModId();

    /**
     * 显示名（量化于 mods.toml 的 {@code displayName}）：闭包里 create 读它。
     *
     * <p>我们的容器在打开模组加载器时从 UMIR 元数据里声明这一项，所以它答的是制品的真实名字，
     * 不是把 id 抄一遍。
     */
    String getDisplayName();

    /**
     * 模组版本（maven 语义的 {@code ArtifactVersion}）：flywheel 用它比版本，mixinextras 用它算 displayTest。
     *
     * <p>版本串来自 UMIR 元数据，折成 {@code DefaultArtifactVersion} 后给出；比较语义见那个类的 javadoc。
     */
    org.apache.maven.artifact.versioning.ArtifactVersion getVersion();
}
