package net.minecraftforge.forgespi.language;

import java.net.URL;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.maven.artifact.versioning.ArtifactVersion;
import org.apache.maven.artifact.versioning.VersionRange;

/**
 * 模组元数据（Forge 1.20.1 的 {@code net.minecraftforge.forgespi.language.IModInfo}，forgespi 7.0.1）。
 *
 * <p><b>上游原文</b>（{@code javap -p} 摘录，成员与嵌套类型逐条对齐）：
 * <pre>
 * public interface IModInfo {
 *   public static final VersionRange UNBOUNDED;
 *   IModFileInfo getOwningFile();      String getModId();        String getDisplayName();
 *   String getDescription();           ArtifactVersion getVersion();
 *   List&lt;? extends IModInfo$ModVersion&gt; getDependencies();
 *   List&lt;? extends ForgeFeature$Bound&gt; getForgeFeatures();
 *   String getNamespace();             Map&lt;String, Object&gt; getModProperties();
 *   Optional&lt;URL&gt; getUpdateURL();      Optional&lt;URL&gt; getModURL();
 *   Optional&lt;String&gt; getLogoFile();    boolean getLogoBlur();
 *   IConfigurable getConfig();
 *   interface ModVersion { ... 8 个成员 ... }   enum Ordering { BEFORE, AFTER, NONE }
 * }                                            enum DependencySide { CLIENT, SERVER, BOTH }
 * </pre>
 *
 * <h2>签名全声明，答不了抛，绝不返回假值</h2>
 *
 * <p>这是我们整个垫片面唯一的一条口径。省略成员的成本不是「少一个方法」，而是模组那一侧得到
 * {@code NoSuchMethodError: IModInfo.getConfig}——那行读起来像「模组编译时 API 版本不对」，**归因指向模组**；
 * 声明并抛得到的是 {@code UnsupportedOperationException: … 未实现：…}，一眼看出是我们的债，日志里还能按码聚合。
 *
 * <p>{@code getForgeFeatures()} 的返回类型在上游是 {@code List<? extends ForgeFeature.Bound>}；{@code ForgeFeature}
 * 不在 forgespi 7.0.1 里（那是 Forge universal jar 一侧的类型），我们没有它的成员表，**不凭猜造一个**。
 * 泛型擦除后描述符是 {@code Ljava/util/List;}，所以这里声明成 {@code List<?>}：链接语义完全等价，
 * 同时不伪造一个我们没见过的类型。
 */
public interface IModInfo {

    /**
     * 上游：没有上下界的版本范围。上游 {@code <clinit>} 的原样调用是
     * {@code MavenVersionAdapter.createFromVersionSpec("")}（空规格串），这里直接调同一个 maven 入口——
     * {@code MavenVersionAdapter} 只是它的薄包装，语义不变：无推荐版本、无限制，任何版本都满足。
     */
    VersionRange UNBOUNDED = unbounded();

    /** 空规格串在 maven 语义里恒合法；这里捕到说明 maven-artifact 换了语义，必须响亮失败而不是给个假范围。 */
    private static VersionRange unbounded() {
        try {
            return VersionRange.createFromVersionSpec("");
        } catch (org.apache.maven.artifact.versioning.InvalidVersionSpecificationException failure) {
            throw new IllegalStateException(
                    "maven 认为空版本范围规格非法——UNBOUNDED 的语义已经变了，不能继续用", failure);
        }
    }

    /** 这个模组属于哪个制品。 */
    IModFileInfo getOwningFile();

    /** 模组 id：上游小写、允许 {@code -} 与 {@code _}，是我们的容器身份也是配置文件名的一半。 */
    String getModId();

    /** 显示名（{@code mods.toml} 的 {@code displayName}；不写时上游回落成 id）。 */
    String getDisplayName();

    /** 描述（{@code mods.toml} 的 {@code description}）。 */
    String getDescription();

    /** 模组版本（maven 语义的 {@code ArtifactVersion}）。 */
    ArtifactVersion getVersion();

    /** 依赖声明（{@code mods.toml} 的 {@code [[dependencies.<modid>]]}）。 */
    List<? extends ModVersion> getDependencies();

    /** Forge 特性上界；返回类型按擦除声明，理由见类注释。 */
    List<?> getForgeFeatures();

    /** 命名空间（上游语义：模组 id 把 {@code -} 换成 {@code _}）。 */
    String getNamespace();

    /** {@code mods.toml} 里 {@code [modproperties]} 段的自定义键值。 */
    Map<String, Object> getModProperties();

    /** {@code updateJSONURL}。 */
    Optional<URL> getUpdateURL();

    /** {@code displayURL}。 */
    Optional<URL> getModURL();

    /** {@code logoFile}。 */
    Optional<String> getLogoFile();

    /** {@code logoBlur}（上游默认 {@code true}）。 */
    boolean getLogoBlur();

    /** 这个模组自己的 TOML 配置（{@code ModConfig} 挂上来的那份）。 */
    IConfigurable getConfig();

    /** 依赖项的一条（上游 {@code IModInfo$ModVersion}：interface）。 */
    interface ModVersion {

        String getModId();

        VersionRange getVersionRange();

        boolean isMandatory();

        Ordering getOrdering();

        DependencySide getSide();

        void setOwner(IModInfo owner);

        IModInfo getOwner();

        Optional<URL> getReferralURL();
    }

    /** 依赖在同级里的先后关系。 */
    enum Ordering {
        BEFORE,
        AFTER,
        NONE
    }

    /** 依赖只在该侧生效。 */
    enum DependencySide {
        CLIENT,
        SERVER,
        BOTH
    }
}
