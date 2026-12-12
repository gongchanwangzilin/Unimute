package dev.unimute.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 渲染档名单只有一份实现（{@link RenderTier#RENDER_PREFIXES}），且它必须与仓内 handoff 实测名单一致。
 *
 * <p>曾经存在第二份实现 {@code RenderTargets}，两份名单会漂：同一件制品在两条路径上分档不同，
 * 而这种缺陷只有对比用例才抓得到。这里断言的就是「只剩一份、且这份对得上文档」。
 */
class RenderTierDocSourceTest {

    private static final Path HANDOFF = Path.of("handoffs", "p5-render-entry-list.md");

    @Test
    void thePrefixListIsTheOneMeasuredInTheHandoffDoc() throws IOException {
        String doc = Files.readString(HANDOFF, StandardCharsets.UTF_8);

        assertEquals(List.of("net/minecraft/client/renderer/", "com/mojang/blaze3d/"),
                RenderTier.RENDER_PREFIXES,
                "命中渲染档的包前缀必须与 handoff 实测名单一致：mojmap 侧只有这两个前缀有类");
        for (String prefix : RenderTier.RENDER_PREFIXES) {
            assertTrue(doc.contains("`" + prefix + "**`"),
                    "handoff 必须逐个写出这个前缀（名单唯一来源）：" + prefix);
        }
    }

    @Test
    void theDeadPackageIsNotAPrefix() {
        assertFalse(RenderTier.isRenderClassName("net/minecraft/client/render/LightTexture"),
                "1.20.1 没有 net/minecraft/client/render/**（映射表里 0 个类行），认它就是零覆盖");
        assertTrue(RenderTier.isRenderClassName("net/minecraft/client/renderer/GameRenderer"),
                "renderer 是 1.20.1 真实存在的渲染包");
        assertTrue(RenderTier.isRenderClassName("com/mojang/blaze3d/systems/RenderSystem"),
                "blaze3d 是明文包名，前缀判据直接可用");
    }

    @Test
    void nonRenderClassesAreNotMisreadAsPrefixHits() {
        assertFalse(RenderTier.isRenderClassName("net/minecraft/world/level/Level"), "普通世界类不是渲染目标");
        assertFalse(RenderTier.isRenderClassName("net/minecraft/client/rendererX/Fake"),
                "前缀必须整段匹配，rendererX 不算 renderer");
        assertFalse(RenderTier.isRenderClassName(null), "没有名字就是不在这份名单里");
    }

    @Test
    void everyCheckSaysWhatItCannotSee() {
        List<String> notes = RenderTier.falseNegatives();

        assertEquals(3, notes.size(), "三查必须各报一条：线程亲和 / 初始化时序 / hook 顺序");
        assertTrue(notes.get(0).startsWith("线程亲和："), "顺序固定：" + notes.get(0));
        assertTrue(notes.get(1).startsWith("初始化时序："), "顺序固定：" + notes.get(1));
        assertTrue(notes.get(2).startsWith("hook 顺序："), "顺序固定：" + notes.get(2));
        for (String note : notes) {
            assertTrue(note.contains("看不到"),
                    "每条都要自报看不到什么，否则玩家会把「可能」读成「确定」：" + note);
            assertFalse(note.contains("确定冲突"), "命中不等于已知冲突：" + note);
        }
    }
}
