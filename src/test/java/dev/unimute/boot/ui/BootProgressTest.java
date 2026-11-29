package dev.unimute.boot.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 启动界面的三件事实：阶段顺序与中文文案固定、文案表缺键就炸而不是兜底、无图形环境逐阶段一行日志。
 *
 * <p>这几条都不是外观问题：阶段文案是用户看进度的唯一途径，错位会让「走到注入」显示成「解析元数据」；
 * 文案键静默兜底会让界面出现 `null`；无头降级缺失会让服务器/CI 上的启动直接崩。
 */
class BootProgressTest {

    /** 与 {@code host/PhaseMachine} 对齐的八段。 */
    private static final List<String> EXPECTED_ZH = List.of(
            "读取制品", "解析元数据", "转换", "映射与预检", "字节码注入", "注册与事件", "入口点", "完成");

    @Test
    void phasesKeepTheOrderAndTheChineseLabelsTheUserSees() {
        BootPhase[] phases = BootPhase.values();
        assertEquals(EXPECTED_ZH.size(), phases.length);
        for (int index = 0; index < phases.length; index++) {
            assertEquals(EXPECTED_ZH.get(index), phases[index].zhLabel());
            assertTrue(phases[index].enLabel().length() > 0);
        }
    }

    @Test
    void unknownTextKeyIsRejectedInsteadOfFallingBack() {
        SplashText text = SplashText.forGlyphs(true);
        assertEquals("阶段", text.get("phase"));
        assertThrows(IllegalArgumentException.class, () -> text.get("no-such-key"));
        assertEquals("phase", SplashText.forGlyphs(false).get("phase"));
    }

    @Test
    void headlessModePrintsOneLinePerPhase() {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (BootProgress progress = BootProgress.headless(new PrintStream(buffer, true, StandardCharsets.UTF_8))) {
            for (BootPhase phase : BootPhase.values()) {
                progress.advance(phase, "example.jar", 3, 7);
            }
        }
        String[] lines = buffer.toString(StandardCharsets.UTF_8).strip().split("\n");
        assertEquals(BootPhase.values().length, lines.length);
        for (int index = 0; index < lines.length; index++) {
            assertTrue(lines[index].startsWith("UNIMUTE_PROGRESS phase="), lines[index]);
            assertTrue(lines[index].contains("handled=3"), lines[index]);
            assertTrue(lines[index].contains("total=7"), lines[index]);
        }
        assertTrue(lines[0].contains("读取制品"), lines[0]);
        assertTrue(lines[lines.length - 1].contains("完成"), lines[lines.length - 1]);
    }
}
