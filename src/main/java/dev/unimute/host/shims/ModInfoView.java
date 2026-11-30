package dev.unimute.host.shims;

import java.util.Objects;

import net.minecraftforge.forgespi.language.IModInfo;
import org.apache.maven.artifact.versioning.ArtifactVersion;

/**
 * 我们答的 {@code IModInfo}：只答容器手上真有的三问——模组 id、显示名、版本。
 *
 * <p>数据来源：{@code ForgeModContainers#forMod} 打开模组加载器时按 UMIR 的
 * {@code mod.id / name / version} 声明一次（{@code ModContainer#declareMetadata}）。没声明就来要会抛——
 * 「没有元数据」与「元数据是空」是两件事，不能共用一个默认值。
 *
 * <p>为什么只答三问：{@code IModInfo} 上游还有依赖清单、forge 特性、更新 URL、logo、配置等成员。
 * 我们的 {@code IModInfo} 垫片目前也只声明到闭包里被引用到的那几个名字（{@code getVersion}、
 * {@code getDisplayName}）——返回空清单会让模组以为「它没有依赖」，那比缺方法更难查。
 */
public final class ModInfoView implements IModInfo {

    private final String modId;
    private final String displayName;
    private final ArtifactVersion version;

    public ModInfoView(String modId, String displayName, ArtifactVersion version) {
        this.modId = Objects.requireNonNull(modId, "modId");
        this.displayName = Objects.requireNonNull(displayName, "displayName");
        this.version = Objects.requireNonNull(version, "version");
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
    public ArtifactVersion getVersion() {
        return version;
    }

    @Override
    public String toString() {
        return modId + "@" + version;
    }
}
