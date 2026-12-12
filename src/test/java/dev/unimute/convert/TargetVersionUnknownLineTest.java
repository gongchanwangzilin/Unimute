package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.FailureKind;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 编号表之外的「更新一代」加载器编号必须被拒，且与「合法但更老的下限」截然分开。
 *
 * <p>为什么需要这一组：{@code TargetVersion} 反推不出 MC 版本线时原来只有一种结局——{@code Undeclared}，
 * 记一条观察放行。对「制品什么都没声明」这是对的；对「制品给了正面证据、只是那条编号属于我们没有的一代」
 * 就成了静默放行：玩家装了一件 26.x 线的制品，我们会把它当 1.20.1 处理，直到运行期才炸，
 * 而日志里没有任何一行说「我们认不出这一代」。
 *
 * <p>同时钉住<b>不许误杀</b>的那一侧：{@code [46,)}、{@code [47,)} 这类下限更老或落在已知家族里的声明
 * 必须照旧放行——把判据写成「表里查不到就拒」会让 1.20.x 的正常制品整批消失。
 */
class TargetVersionUnknownLineTest {

    private static TargetVersion decider(String loader, String range) {
        return TargetVersion.decide(
                List.of(),
                loader,
                List.of(new TargetVersion.LoaderVersion("META-INF/neoforge.mods.toml", range)),
                "test");
    }

    /** 26.x 线（26.1 起 MC 换编号；NeoForge 编号表只到 21.1）必须被判成「我们认不出的新线」，不是观察。 */
    @Test
    void neoforgeTwentySixLineIsAnUnknownLine() {
        TargetVersion verdict = decider("neoforge", "[26.0,)");

        TargetVersion.UnknownLine unknown = assertInstanceOf(TargetVersion.UnknownLine.class, verdict);
        assertTrue(unknown.detail().contains("26.0"), "拒绝理由必须贴出制品声明的原文，实际: " + unknown.detail());
        assertTrue(unknown.detail().contains("neoforge"), "拒绝理由必须说明是哪一家的编号线，实际: " + unknown.detail());
    }

    /** Forge 的编号是自有序列（已知到 47），62 线同样属于「我们还没有的一代」。 */
    @Test
    void forgeSixtyTwoLineIsAnUnknownLine() {
        assertInstanceOf(TargetVersion.UnknownLine.class, decider("forge", "[62,)"));
    }

    /**
     * 产品路径上的结局：带码拒绝、归 {@code LOADER_DEFECT}。
     *
     * <p>归责是这一条的重点：缺的是我们的编号表，不是模组写了坏版本。报成 {@code MOD_DEFECT}
     * 会让「按码聚合」把我们的表缺口算到模组头上，而那正是玩家最容易被误导的一栏。
     */
    @Test
    void unknownLineIsRefusedWithItsOwnCodeOnTheProductPath(@TempDir Path directory) throws IOException {
        String toml = """
                modLoader="javafml"
                loaderVersion="[26.0,)"
                license="MIT"

                [[mods]]
                modId="neonomod"
                version="1.2.3"
                displayName="Neo 26 Mod"

                [[dependencies.neonomod]]
                modId="neoforge"
                type="required"
                versionRange="[26.0,)"
                """;
        Path jar = ModJarBuilder.neoForge("neonomod-1.2.3.jar", toml)
                .modClass("com.example.mod.NeoMod", "neonomod", true)
                .write(directory.resolve("mods"));

        NeoForgeConverter.Outcome.Refused refused =
                assertInstanceOf(NeoForgeConverter.Outcome.Refused.class, new NeoForgeConverter().convert(jar));

        assertEquals("TARGET_VERSION_UNKNOWN_LINE", refused.refusal().code());
        assertEquals(
                FailureKind.LOADER_DEFECT,
                refused.refusal().kind(),
                "缺的是我们的编号表，不许记成模组缺陷");
        assertEquals("CLS-028", refused.refusal().clause(), "版本声明表是唯一来源，判据挂在 CLS-028");
    }

    /**
     * 反向：合法但更老的下限不许被新判据拦下。
     *
     * <p>三条都是真实语料里出现过的形态：{@code forge [46,)}（1.20 线及以后）、{@code forge [47,)}
     * （1.20.1 线）、{@code neoforge [47.1,)}（NeoForge 从 Forge 分叉出来的那条线）。
     */
    @Test
    void olderButKnownLowerBoundsStillPass() {
        assertInstanceOf(TargetVersion.Accept.class, decider("forge", "[46,)"));
        assertInstanceOf(TargetVersion.Accept.class, decider("forge", "[47,)"));
        assertInstanceOf(TargetVersion.Accept.class, decider("neoforge", "[47.1,)"));
    }

    /**
     * 反向：认不出「具体次版本」跟「认不出整代」是两件事，前者必须照旧记观察放行。
     *
     * <p>{@code neoforge [47,)} 没有次版本、{@code [1,)} 是作者写的恒真下限——两种都在已知家族或已知代之下，
     * 证据不足以说「它比我们新」，按「判不了就记观察」处理。把它们也拒掉就是新的误杀面。
     */
    @Test
    void unknownMinorOrTautologicalLowerBoundStaysAnObservation() {
        assertInstanceOf(TargetVersion.Undeclared.class, decider("neoforge", "[47,)"));
        assertInstanceOf(TargetVersion.Undeclared.class, decider("neoforge", "[1,)"));
    }

    /** Fabric loader 的编号不编码 MC 版本：对它恒不判「新线」，否则整批 Fabric 制品会被误杀。 */
    @Test
    void fabricLoaderNumberingNeverCountsAsAnUnknownLine() {
        assertInstanceOf(TargetVersion.Undeclared.class, decider("fabric", "[0.15,)"));
    }

    /** 声明了满足的 MC 区间时，编号线不参与否决：两道闸门独立，区间说是 1.20.1 就按 1.20.1 走。 */
    @Test
    void declaredMinecraftRangeOutranksTheLoaderLine() {
        TargetVersion verdict = TargetVersion.decide(
                List.of("1.20.1"),
                "neoforge",
                List.of(new TargetVersion.LoaderVersion("META-INF/neoforge.mods.toml", "[26.0,)")),
                "test");

        assertInstanceOf(TargetVersion.Accept.class, verdict);
    }
}
