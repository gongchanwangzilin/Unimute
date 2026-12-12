package dev.unimute.plan;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 渲染档名单**只有一个来源**：{@link RenderTargets#PREFIXES} 必须与 handoff 实测名单逐条一致。
 *
 * <p>这份一致性断言是给后来人看的：两份名单各自维护，迟早漂成两个口径，而渲染档的风险行会按漂掉的那份去判。
 */
class RenderTargetsTest {

    @Test
    void prefixesMatchTheHandoffListExactly() throws java.io.IOException {
        // 名单随仓库走：handoff 文档必须在仓内（`handoffs/`），不许读 Capy Drive 的路径——
        // 那样这条一致性断言在 CI 上根本跑不起来（本机绿、CI 红，等于没有这条闸门）。
        Path handoff = Path.of("handoffs", "p5-render-entry-list.md");
        assertTrue(Files.exists(handoff), "名单文档必须随仓库提交：" + handoff.toAbsolutePath());
        String text = Files.readString(handoff);
        for (String prefix : RenderTargets.PREFIXES) {
            assertTrue(text.contains(prefix),
                    "handoff 名单里必须列出这条前缀（否则代码与实测名单已经漂开）: " + prefix);
        }
    }

    @Test
    void renderTargetsAreRecognisedByPackageOnly() {
        assertTrue(RenderTargets.isRenderTarget("net/minecraft/client/renderer/GameRenderer"));
        assertTrue(RenderTargets.isRenderTarget("com/mojang/blaze3d/systems/RenderSystem"));
        assertTrue(RenderTargets.isRenderTarget("net/minecraft/client/render/LightTexture"));
        assertFalse(RenderTargets.isRenderTarget("net/minecraft/world/level/Level"),
                "普通成员不许被渲染档命中——那会把 normal 制品推进风险行");
        assertFalse(RenderTargets.isRenderTarget("net/minecraft/client/rendererX/Fake"),
                "前缀必须按目录边界匹配，不许把 rendererX 也算进来");
        assertFalse(RenderTargets.isRenderTarget(null));
    }

    @Test
    void everyQueryCarriesItsOwnFalseNegative() {
        List<String> notes = RenderTargets.falseNegatives();
        assertTrue(notes.size() == 3, "三查各要一条自报假阴性: " + notes);
        assertTrue(notes.get(0).startsWith("线程亲和："));
        assertTrue(notes.get(1).startsWith("初始化时序："));
        assertTrue(notes.get(2).startsWith("hook 顺序："));
        assertTrue(notes.stream().allMatch(note -> note.contains("看不到")),
                "每条都要写清「我们看不到什么」，否则玩家拿到的就是「确定」而不是「可能」: " + notes);
    }
}
