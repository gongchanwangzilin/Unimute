package dev.unimute.host.shims;

import java.net.URL;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import net.minecraftforge.forgespi.language.IConfigurable;
import net.minecraftforge.forgespi.language.IModFileInfo;
import net.minecraftforge.forgespi.language.IModInfo;
import org.apache.maven.artifact.versioning.ArtifactVersion;

/**
 * 我们这条链上的 {@link IModInfo} 实现：只答真有的四问（id、显示名、命名空间、版本），其余成员逐条抛。
 *
 * <p>为什么不是「没声明的就不存在」：省略成员会让模组读到 {@code NoSuchMethodError: IModInfo.getConfig}，
 * 那行把责任指给模组；声明并抛得到的是带码的 {@code UnsupportedOperationException}，责任在我们、
 * 而且日志里能按码聚合。所以这里每个答不了的成员都抛，理由写清缺哪一类元数据。
 *
 * <p>依赖表（{@code getDependencies()}）是真值：转换产物的 {@code UmIr.Dependency} 表由容器声明时带进来，
 * 每条回答模组 id、版本范围、是否强制；上游那三个我们还没读的键（order/side/referralUrl）在
 * {@link ModVersionView} 里逐条抛。
 *
 * <p>为什么不是「给个空值先跑起来」：{@code Optional.empty()} 在 {@code getLogoFile()} 上含义是「模组没写 logo」，
 * 空 {@code Map} 在 {@code getModProperties()} 上含义是「没写 modproperties」——那都是上游语义里的**真值**。
 * 我们用它冒充「我们还没读这一项」，模组就会按「作者没写」分支，症状落在作者身上。
 */
public final class ModInfoView implements IModInfo {

    /**
     * 未实现成员抛出的理由前缀；按它聚合就能数出「元数据面还差哪些」。
     *
     * <p>码串只在 {@code failure/LedgerCodes} 定义一次（L1 栏），这里引用它并补一个空格当消息前缀——
     * 本栏只负责产出点，不另立一份字面量。
     */
    private static final String UNIMPLEMENTED = dev.unimute.failure.LedgerCodes.MODINFO_UNIMPLEMENTED + " ";

    private final String modId;
    private final String displayName;
    private final String namespace;
    private final ArtifactVersion version;
    private final List<? extends ModVersion> dependencies;

    public ModInfoView(String modId, String displayName, String namespace, ArtifactVersion version,
            List<? extends ModVersion> dependencies) {
        this.modId = Objects.requireNonNull(modId, "modId");
        this.displayName = Objects.requireNonNull(displayName, "displayName");
        this.namespace = Objects.requireNonNull(namespace, "namespace");
        this.version = Objects.requireNonNull(version, "version");
        this.dependencies = List.copyOf(Objects.requireNonNull(dependencies, "dependencies"));
        for (ModVersion dependency : this.dependencies) {
            dependency.setOwner(this);
        }
    }

    @Override
    public String getModId() {
        return modId;
    }

    @Override
    public String getDisplayName() {
        return displayName;
    }

    @Override
    public String getNamespace() {
        return namespace;
    }

    @Override
    public ArtifactVersion getVersion() {
        return version;
    }

    @Override
    public IModFileInfo getOwningFile() {
        throw unimplemented("getOwningFile", "还拿不出这个模组所属制品的 IModFileInfo（容器只记 id 与版本）");
    }

    @Override
    public String getDescription() {
        throw unimplemented("getDescription", "UMIR 元数据里还没带 description 这一项");
    }

    @Override
    public List<? extends ModVersion> getDependencies() {
        return dependencies;
    }

    @Override
    public List<?> getForgeFeatures() {
        throw unimplemented("getForgeFeatures", "ForgeFeature 的成员表我们没有（它不在 forgespi 里）");
    }

    @Override
    public Map<String, Object> getModProperties() {
        throw unimplemented("getModProperties", "mods.toml 的 [modproperties] 段还没有进 UMIR 元数据");
    }

    @Override
    public Optional<URL> getUpdateURL() {
        throw unimplemented("getUpdateURL", "updateJSONURL 还没有进 UMIR 元数据");
    }

    @Override
    public Optional<URL> getModURL() {
        throw unimplemented("getModURL", "displayURL 还没有进 UMIR 元数据");
    }

    @Override
    public Optional<String> getLogoFile() {
        throw unimplemented("getLogoFile", "logoFile 还没有进 UMIR 元数据");
    }

    @Override
    public boolean getLogoBlur() {
        throw unimplemented("getLogoBlur", "logoBlur 还没有进 UMIR 元数据");
    }

    @Override
    public IConfigurable getConfig() {
        throw unimplemented("getConfig", "配置面还没有可查询的 TOML 树（IConfigurable 只声明了类型）");
    }

    private static UnsupportedOperationException unimplemented(String member, String why) {
        return new UnsupportedOperationException(UNIMPLEMENTED + "IModInfo#" + member + ": " + why
                + "。返回空值会被模组当成「作者没写这一项」，比缺成员更难查");
    }

    @Override
    public String toString() {
        return modId + "@" + version;
    }
}
