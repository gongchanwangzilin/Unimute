package net.minecraftforge.event;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.event.IModBusEvent;
import net.minecraftforge.forgespi.language.IModInfo;
import org.apache.maven.artifact.versioning.ArtifactVersion;
import net.minecraft.class_32;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 ModMismatchEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class ModMismatchEvent extends Event implements IModBusEvent
{

    private final class_32.class_7411 levelDirectory;

    private final HashMap<String, MismatchedVersionInfo> versionDifferences;

    private final HashMap<String, ModContainer> resolved;

    public ModMismatchEvent(class_32.class_7411 levelDirectory, Map<String, ArtifactVersion> previousVersions, Map<String, ArtifactVersion> missingVersions)
    {
        this.levelDirectory = levelDirectory;
        this.resolved = new HashMap<>(previousVersions.size());
        this.versionDifferences = new HashMap<>();
        previousVersions.forEach((modId, version) -> versionDifferences.put(modId, new MismatchedVersionInfo(version, ModList.get()
                .getModContainerById(modId)
                .map(ModContainer::getModInfo)
                .map(IModInfo::getVersion)
                .orElse(null))));

        missingVersions.forEach((modId, version) -> versionDifferences.put(modId, new MismatchedVersionInfo(version, null)));
    }

    public class_32.class_7411 getLevelDirectory()
    {
        return this.levelDirectory;
    }

    public ArtifactVersion getPreviousVersion(String modId)
    {
        if (this.versionDifferences.containsKey(modId))
            return this.versionDifferences.get(modId).oldVersion();

        return null;
    }

    public ArtifactVersion getCurrentVersion(String modid)
    {
        if (this.versionDifferences.containsKey(modid))
            return this.versionDifferences.get(modid).newVersion();

        return null;
    }

    public void markResolved(String modId)
    {
        final var resolvedBy = ModLoadingContext.get().getActiveContainer();
        resolved.putIfAbsent(modId, resolvedBy);
    }

    public boolean wasResolved(String modId)
    {
        return this.resolved.containsKey(modId);
    }

    public Optional<MismatchedVersionInfo> getVersionDifference(String modid)
    {
        return Optional.ofNullable(this.versionDifferences.get(modid));
    }

    public Optional<ModContainer> getResolver(String modid)
    {
        return Optional.ofNullable(this.resolved.get(modid));
    }

    public boolean anyUnresolved()
    {
        return resolved.size() < versionDifferences.size();
    }

    public Stream<MismatchResolutionResult> getUnresolved()
    {
        return versionDifferences.keySet().stream()
                .filter(modid -> !resolved.containsKey(modid))
                .map(unresolved -> new MismatchResolutionResult(unresolved, versionDifferences.get(unresolved), null))
                .sorted(Comparator.comparing(MismatchResolutionResult::modid));
    }

    public boolean anyResolved()
    {
        return !resolved.isEmpty();
    }

    public Stream<MismatchResolutionResult> getResolved()
    {
        return resolved.keySet().stream()
                .map(modid -> new MismatchResolutionResult(modid, versionDifferences.get(modid), resolved.get(modid)))
                .sorted(Comparator.comparing(MismatchResolutionResult::modid));
    }

    public record MismatchResolutionResult(String modid, MismatchedVersionInfo versionDifference, ModContainer resolver)
    {
        public boolean wasSelfResolved()
        {
            return resolver != null && resolver.getModId().equals(modid);
        }
    }

    public record MismatchedVersionInfo(ArtifactVersion oldVersion, ArtifactVersion newVersion)
    {
        public boolean isMissing()
        {
            return newVersion == null;
        }

        public boolean wasUpgrade()
        {
            return newVersion != null && newVersion.compareTo(oldVersion) > 0;
        }
    }
}
