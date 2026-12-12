package dev.unimute.adapt.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 1.20.1 Forge 线的身份作答：答 Forge、不答 NeoForge。
 *
 * <p><b>为什么断言 {@code isNeoForge() == false}</b>：1.20.1 的 NeoForge（47.x）是 Forge 47.x 的分叉，
 * 两者共用 {@code mods.toml} 与 {@code net.minecraftforge} 包名；{@code net.neoforged} 面我们一个类都没实现
 * （语料 45 件 + 候选件逐类扫常量池，引用 0）。答 {@code true} 会让模组走进
 * {@code if (isNeoForge()) { … net.neoforged.* … }} 那条分支，然后在运行期抛
 * {@code NoClassDefFoundError}——那不是兼容，是把失败推到看不见的地方。答 {@code false} 与我们所提供的
 * API 面一致：Forge 线制品按 Forge 分支能跑。
 */
class ForgeLineIdentityTest {

    @Test
    void forgeLineAnswersForgeTrueAndNeoForgeFalse() {
        assertTrue(ForgeLineIdentity.isForge(), "1.20.1 Forge 线制品就是 Forge 家族");
        assertFalse(
                ForgeLineIdentity.isNeoForge(),
                "答 true 会把模组推进我们没实现的 net.neoforged 面；这里必须是 false");
        assertEquals("forge-line", ForgeLineIdentity.FAMILY);
    }

    @Test
    void observationLineCarriesBothCountsAndEveryArtifactName() {
        String line = ForgeLineIdentity.observationLine(
                List.of("geckolib-forge-1.20.1-4.8.6.jar", "create-1.20.1-6.0.8.jar"),
                List.of("create-1.20.1-6.0.8.jar"));

        assertTrue(line.contains("推定 2 件"), "N 必须是推定的件数，实际：" + line);
        assertTrue(line.contains("其中 1 件引用了身份查询符号"), "M 必须是其中引用了符号的件数，实际：" + line);
        assertTrue(line.contains("geckolib-forge-1.20.1-4.8.6.jar"), "要逐个列制品名，实际：" + line);
        assertTrue(line.contains("create-1.20.1-6.0.8.jar"), "要逐个列制品名，实际：" + line);
        assertTrue(line.contains("按引用计，未区分是否可达"), "按引用计要写在行里，不许说成「确实会问」：" + line);
    }

    @Test
    void observationLineRefusesReferrerOutsideTheForgeLineSet() {
        IllegalArgumentException refused = assertThrows(
                IllegalArgumentException.class,
                () -> ForgeLineIdentity.observationLine(
                        List.of("a.jar"), List.of("b.jar")),
                "两个数对不上时必须立刻暴露，不许印一行自相矛盾的观测");
        assertTrue(refused.getMessage().contains("b.jar"), "要点名那一件：" + refused.getMessage());
    }

    @Test
    void emptyCorpusStillPrintsZeroes() {
        String line = ForgeLineIdentity.observationLine(List.of(), List.of());

        assertTrue(line.contains("推定 0 件"), line);
        assertTrue(line.contains("其中 0 件"), line);
        assertTrue(line.contains("（无）"), "空集要明写「（无）」，不许留一个空格让人猜：" + line);
    }
}
