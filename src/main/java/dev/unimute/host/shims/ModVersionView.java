package dev.unimute.host.shims;

import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraftforge.forgespi.language.IModInfo;
import org.apache.maven.artifact.versioning.InvalidVersionSpecificationException;
import org.apache.maven.artifact.versioning.VersionRange;

/**
 * {@link IModInfo.ModVersion} 的实现：一条依赖声明。
 *
 * <p>回答得出的是<b>转换产物里真的有的</b>三项：模组 id、版本范围、是否强制（{@code REQUIRED}）。上游还有
 * {@code getOrdering()}、{@code getSide()}、{@code getReferralURL()}——我们的 {@code UmIr.Dependency}
 * 不带这三样（{@code order}/{@code side}/{@code referralUrl} 三个键还没进转换产物），所以它们逐条抛并带码，
 * 而不是回落到 {@code NONE}/{@code BOTH}/{@code Optional.empty()}：那三个在 mods.toml 里都是**作者写下的真值**，
 * 拿它们冒充「我们没读」，模组就会按「作者没指定」分支。
 */
public final class ModVersionView implements IModInfo.ModVersion {

    /** 码串只在 {@code failure/LedgerCodes} 定义一次（L1 栏）；这里补前缀文字，本栏只负责产出点。 */
    private static final String UNIMPLEMENTED =
            dev.unimute.failure.LedgerCodes.MODINFO_UNIMPLEMENTED + " IModInfo$ModVersion#";
    /** 版本范围读不懂时的码：它指向转换产物里那条范围串，不是「没有限制」。 */
    public static final String RANGE_UNREADABLE =
            dev.unimute.failure.LedgerCodes.MODINFO_DEPENDENCY_RANGE_UNREADABLE + " ";

    private final String modId;
    private final String versionRangeSpec;
    private final boolean mandatory;
    private IModInfo owner;

    ModVersionView(String modId, String versionRangeSpec, boolean mandatory) {
        this.modId = Objects.requireNonNull(modId, "modId");
        this.versionRangeSpec = versionRangeSpec;
        this.mandatory = mandatory;
    }

    /** 把转换产物的依赖表折成这一族；顺序照产物原样（产物侧已按固定键排序）。 */
    public static List<IModInfo.ModVersion> fromDependencies(List<dev.unimute.ir.UmIr.Dependency> dependencies) {
        List<IModInfo.ModVersion> views = new ArrayList<>(dependencies.size());
        for (dev.unimute.ir.UmIr.Dependency dependency : dependencies) {
            views.add(new ModVersionView(
                    dependency.modId(),
                    dependency.versionRange(),
                    dependency.kind() == dev.unimute.ir.UmIr.DependencyKind.REQUIRED));
        }
        return List.copyOf(views);
    }

    @Override
    public String getModId() {
        return modId;
    }

    @Override
    public VersionRange getVersionRange() {
        if (versionRangeSpec == null || versionRangeSpec.isBlank()) {
            return IModInfo.UNBOUNDED;
        }
        try {
            return VersionRange.createFromVersionSpec(versionRangeSpec);
        } catch (InvalidVersionSpecificationException failure) {
            throw new IllegalStateException(
                    RANGE_UNREADABLE + modId + " 的版本范围读不懂: '" + versionRangeSpec + "'", failure);
        }
    }

    @Override
    public boolean isMandatory() {
        return mandatory;
    }

    @Override
    public IModInfo.Ordering getOrdering() {
        throw new UnsupportedOperationException(UNIMPLEMENTED + "getOrdering: 转换产物不带 order 键，"
                + "返回 NONE 会被读成「作者没指定顺序」——那是真值，不是我们没读");
    }

    @Override
    public IModInfo.DependencySide getSide() {
        throw new UnsupportedOperationException(UNIMPLEMENTED + "getSide: 转换产物不带 side 键，"
                + "返回 BOTH 会被读成「作者要求两侧都装」——那是真值，不是我们没读");
    }

    @Override
    public void setOwner(IModInfo owner) {
        this.owner = Objects.requireNonNull(owner, "owner");
    }

    @Override
    public IModInfo getOwner() {
        return owner;
    }

    @Override
    public Optional<URL> getReferralURL() {
        throw new UnsupportedOperationException(UNIMPLEMENTED + "getReferralURL: 转换产物不带 referralUrl 键，"
                + "返回空 Optional 会被读成「作者没写」");
    }

    @Override
    public String toString() {
        return modId + " " + (versionRangeSpec == null || versionRangeSpec.isBlank() ? "(any)" : versionRangeSpec);
    }
}
