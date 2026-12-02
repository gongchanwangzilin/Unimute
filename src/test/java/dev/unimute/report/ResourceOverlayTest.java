package dev.unimute.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 叠放报告的用例判三件事：<b>每处同名都列出来</b>、<b>合并与替换分开</b>、
 * <b>玩家包参与时给选择而不是替他改文件</b>。另外判一条：报告从不拦加载——
 * 它没有「拒绝」这个出口。
 */
class ResourceOverlayTest {

    private static List<ResourceOverlay.Source> sources() {
        return List.of(
                new ResourceOverlay.Source(
                        "minecraft",
                        ResourceOverlay.Layer.VANILLA,
                        15,
                        List.of(
                                "assets/minecraft/textures/block/stone.png",
                                "assets/minecraft/lang/en_us.json",
                                "data/minecraft/tags/blocks/mineable/pickaxe.json")),
                new ResourceOverlay.Source(
                        "sodium",
                        ResourceOverlay.Layer.MOD,
                        -1,
                        List.of(
                                "assets/minecraft/textures/block/stone.png",
                                "assets/sodium/shaders/block.json")),
                new ResourceOverlay.Source(
                        "my-texture-pack.zip",
                        ResourceOverlay.Layer.PLAYER_PACK,
                        12,
                        List.of("assets/minecraft/lang/en_us.json")));
    }

    @Test
    void everyCollisionIsListedWithWinnerOverriddenAndMergeOrReplace() {
        List<String> lines = ResourceOverlay.report(sources(), 15).collisions().stream()
                .map(ResourceOverlay.Collision::line)
                .toList();
        assertEquals(
                List.of(
                        "assets/minecraft/lang/en_us.json ← 胜出 my-texture-pack.zip，被覆盖 minecraft（合并）",
                        "assets/minecraft/textures/block/stone.png ← 胜出 sodium，被覆盖 minecraft（替换）"),
                lines,
                "同名两处：语言文件合并且玩家包胜出，贴图是替换");
    }

    @Test
    void onlyPlayerPackCollisionsBecomeAChoice() {
        ResourceOverlay.Report report = ResourceOverlay.report(sources(), 15);
        assertEquals(1, report.playerChoices().size(), "只有玩家包参与的那一处才需要玩家决定");
        assertEquals("assets/minecraft/lang/en_us.json", report.playerChoices().get(0).path());
        String text = ResourceOverlay.text(report);
        assertTrue(text.contains("你的资源包 my-texture-pack.zip 盖住了 minecraft 的同名文件"),
                "「需要你决定」那一行必须点名是哪个包盖住了谁: " + text);
        assertTrue(text.contains("同名文件 2 处"), "处数写出来: " + text);
    }

    @Test
    void aLowerPriorityPlayerPackIsNamedAsTheCoveredSide() {
        List<ResourceOverlay.Source> reversed = List.of(
                new ResourceOverlay.Source(
                        "my-texture-pack.zip", ResourceOverlay.Layer.PLAYER_PACK, 15,
                        List.of("assets/minecraft/lang/en_us.json")),
                new ResourceOverlay.Source(
                        "sodium", ResourceOverlay.Layer.MOD, -1,
                        List.of("assets/minecraft/lang/en_us.json")));
        ResourceOverlay.Report report = ResourceOverlay.report(reversed, 15);
        assertEquals(1, report.playerChoices().size(), "玩家包在下面也是「涉及你」");
        assertTrue(report.playerChoices().get(0).choiceLine().contains("模组的 sodium 提供的这一份被你的资源包"),
                "两种方向的句子不同：谁盖住谁必须说对，否则玩家会去删错那一份: "
                        + report.playerChoices().get(0).choiceLine());
    }

    @Test
    void contributionsCountBothRootsPerSource() {
        ResourceOverlay.Report report = ResourceOverlay.report(sources(), 15);
        ResourceOverlay.Contribution vanilla = report.contributions().get(0);
        assertEquals(2, vanilla.assets(), "assets 两条：贴图与语言文件");
        assertEquals(1, vanilla.data(), "data 一条：标签");
        assertEquals(List.of("minecraft"), vanilla.namespaces());
        ResourceOverlay.Contribution mod = report.contributions().get(1);
        assertEquals(2, mod.assets(), "sodium 两条 assets：贴图 + shaders");
        assertEquals(0, mod.data(), "这一件没有 data 条目");
    }

    @Test
    void aPackFormatMismatchIsAWarningNeverAGate() {
        ResourceOverlay.Report report = ResourceOverlay.report(sources(), 15);
        assertEquals(1, report.warnings().size(), "只提醒一条：玩家包声明 12，本次游戏 15");
        assertTrue(report.warnings().get(0).contains(ResourceOverlay.CODE_RESOURCE_PACK_FORMAT_INCOMPATIBLE));
        assertTrue(report.warnings().get(0).contains("subject=player-pack"),
                "同一个码两个来源：玩家包与模组包用 subject 区分，不许为它们各造一个码");
        assertTrue(report.warnings().get(0).contains("只提醒、不拦"), "上游只报警，我们也不拦");
        assertFalse(
                ResourceOverlay.text(report).contains("拒绝"),
                "资源层没有「拒绝」这个出口：把它当成闸，几乎没有任何整合包能启动");
    }

    @Test
    void tagsAndLanguageMergeEverythingElseReplaces() {
        assertEquals(ResourceOverlay.Resolution.MERGED, ResourceOverlay.resolutionOf("data/minecraft/tags/x.json"));
        assertEquals(ResourceOverlay.Resolution.MERGED, ResourceOverlay.resolutionOf("assets/a/lang/zh_cn.json"));
        assertEquals(ResourceOverlay.Resolution.REPLACED, ResourceOverlay.resolutionOf("assets/a/models/x.json"));
        assertEquals(ResourceOverlay.Resolution.REPLACED, ResourceOverlay.resolutionOf("data/a/recipes/x.json"));
    }
}
