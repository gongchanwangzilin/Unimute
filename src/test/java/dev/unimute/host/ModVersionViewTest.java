package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.host.shims.ModVersionView;
import dev.unimute.ir.UmIr;
import java.util.List;
import net.minecraftforge.forgespi.language.IModInfo;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;
import org.junit.jupiter.api.Test;

/**
 * {@link ModVersionView}：依赖声明的三个真值与三个「我们还没读」的键。
 *
 * <p>真值来自转换产物：{@code UmIr.Dependency#modId}、{@code #versionRange}、{@code #kind}（{@code REQUIRED}
 * 即强制）。还没读的是 mods.toml 的 {@code order}/{@code side}/{@code referralUrl} 三个键——它们在产物里没有，
 * 所以逐条抛，而不是回落到 {@code NONE}/{@code BOTH}/{@code empty()}：那三个在模组作者笔下都是**写下来的真值**，
 * 拿它们冒充「我们没读」，模组就会按「作者没指定」走分支。
 */
class ModVersionViewTest {

    private static UmIr.Dependency dependency(String modId, UmIr.DependencyKind kind, String range) {
        return new UmIr.Dependency(modId, kind, range, new UmIr.Origin("forge", "mods.toml", "/dependencies"));
    }

    @Test
    void answersTheThreeValuesTheConversionProductReallyHas() {
        List<IModInfo.ModVersion> views = ModVersionView.fromDependencies(List.of(
                dependency("minecraft", UmIr.DependencyKind.REQUIRED, "[1.20.1,1.21)"),
                dependency("curios", UmIr.DependencyKind.RECOMMENDS, ""),
                dependency("embeddium", UmIr.DependencyKind.BREAKS, null)));

        assertEquals(3, views.size(), "依赖表按产物原样折出来");
        assertEquals("minecraft", views.get(0).getModId());
        assertTrue(views.get(0).isMandatory(), "REQUIRED 是强制依赖");
        assertTrue(views.get(0).getVersionRange().containsVersion(new DefaultArtifactVersion("1.20.1")));
        assertFalse(views.get(0).getVersionRange().containsVersion(new DefaultArtifactVersion("1.21")));

        assertFalse(views.get(1).isMandatory(), "RECOMMENDS 不强制");
        assertFalse(views.get(1).getVersionRange().hasRestrictions(),
                "没写范围就是无限制（上游 UNBOUNDED），不是「我们没读到」");

        assertFalse(views.get(2).isMandatory(), "BREAKS 不是强制依赖");
        assertFalse(views.get(2).getVersionRange().hasRestrictions(), "null 范围同样是无限制");
    }

    @Test
    void unreadableRangeThrowsWithItsOwnCodeInsteadOfMatchingEverything() {
        // 这条码在 failure/LedgerCodes 登记（L1 栏），所以断言直接对着登记值：产出的串必须就是那个码，
        // 不是「看起来像」的另一个前缀。
        assertUnreadable("1.20.1");
    }

    @Test
    void halfWrittenIntervalIsAlsoReportedWithItsCode() {
        // 真机上最容易写错的一种：左边开了括号、右边没闭合。它必须落在同一个码上，不许被当成「没有限制」。
        assertUnreadable("[1,");
    }

    private static void assertUnreadable(String spec) {
        List<IModInfo.ModVersion> views = ModVersionView.fromDependencies(List.of(
                dependency("broken", UmIr.DependencyKind.REQUIRED, spec)));
        IllegalStateException failure = assertThrows(IllegalStateException.class, () -> views.get(0).getVersionRange());
        assertTrue(failure.getMessage().startsWith(dev.unimute.failure.LedgerCodes.MODINFO_DEPENDENCY_RANGE_UNREADABLE),
                "必须带登记过的那条码，便于按码聚合: " + failure.getMessage());
        assertTrue(failure.getMessage().startsWith(ModVersionView.RANGE_UNREADABLE),
                "消息前缀要与产出点一致: " + failure.getMessage());
        assertTrue(failure.getMessage().contains(spec), "要把原文贴出来: " + failure.getMessage());
    }

    @Test
    void keysWeDidNotReadThrowInsteadOfFakingUpstreamDefaults() {
        List<IModInfo.ModVersion> views = ModVersionView.fromDependencies(List.of(
                dependency("minecraft", UmIr.DependencyKind.REQUIRED, "[1.20.1]")));
        IModInfo.ModVersion dependency = views.get(0);
        assertThrows(UnsupportedOperationException.class, dependency::getOrdering);
        assertThrows(UnsupportedOperationException.class, dependency::getSide);
        assertThrows(UnsupportedOperationException.class, dependency::getReferralURL);
    }

    @Test
    void ownerIsWiredWhenTheInfoViewIsBuilt() {
        dev.unimute.host.shims.ModInfoView info = new dev.unimute.host.shims.ModInfoView(
                "meadow", "Meadow", "meadow", new DefaultArtifactVersion("1.3.0"),
                ModVersionView.fromDependencies(List.of(
                        dependency("minecraft", UmIr.DependencyKind.REQUIRED, "[1.20.1,1.21)"))));
        assertEquals(info, info.getDependencies().get(0).getOwner(), "依赖的 owner 必须是建它的那个 IModInfo");
    }
}
