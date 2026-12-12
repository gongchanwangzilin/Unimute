package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * 「Forge 线身份分不清」这条债的产出点：只在**真的探 NeoForge 面**时产出。
 *
 * <p>语料 45 件里 Forge 线 23 件，其中真引用 {@code net/neoforged} 的只有 2 件（BadOptimizations、ModernFix）。
 * 如果对 23 件一律记债，等于把 21 件「判定正确」的正常制品记成我方债——那正是队规里说的
 * 「用报表惩罚正确判定」。所以这条判据必须**证伪**：不探的那 21 件不许产出。
 */
class ForgeLineGapTest {

    private static LoaderClaims.Chosen chosen(LoaderClaims.Format format) {
        return new LoaderClaims.Chosen(format, List.of(), false, List.of(), LoaderClaims.By.EVIDENCE, "test");
    }

    private static NeoForgeIdentityReferences.Scan withHits() {
        return new NeoForgeIdentityReferences.Scan(List.of(new NeoForgeIdentityReferences.Hit(
                "me/thosea/badoptimizations/platform/PlatformMethods.class",
                List.of("net/neoforged/fml/ModList"))));
    }

    @Test
    void forgeLineArtifactThatProbesNeoForgeGetsTheGap() {
        Optional<String> line = ForgeLineGap.lineFor(chosen(LoaderClaims.Format.FORGE), withHits(), "badoptimizations.jar");

        assertTrue(line.isPresent(), "探了 NeoForge 面的 Forge 线制品必须记债");
        assertTrue(line.get().startsWith("LOADER_FAMILY_AMBIGUOUS"), "码必须是登记过的那一枚：" + line.get());
        assertTrue(line.get().contains("badoptimizations.jar"), "证据行要点名制品：" + line.get());
        assertTrue(line.get().contains("按引用计"), "按引用计要写清楚：" + line.get());
        assertTrue(line.get().contains("isNeoForge()=false"), "要写明我们答的是什么：" + line.get());
    }

    @Test
    void forgeLineArtifactThatDoesNotProbeNeoForgeStaysClean() {
        NeoForgeIdentityReferences.Scan none = new NeoForgeIdentityReferences.Scan(List.of());

        Optional<String> line = ForgeLineGap.lineFor(chosen(LoaderClaims.Format.FORGE), none, "create-1.20.1-6.0.8.jar");

        assertFalse(line.isPresent(), "没探 NeoForge 面的正常 Forge 制品不许记债");
    }

    @Test
    void fabricArtifactNeverGetsTheGap() {
        Optional<String> line =
                ForgeLineGap.lineFor(chosen(LoaderClaims.Format.FABRIC), withHits(), "sodium-fabric.jar");

        assertFalse(line.isPresent(), "Fabric 制品不在这条债的范围内");
    }
}
