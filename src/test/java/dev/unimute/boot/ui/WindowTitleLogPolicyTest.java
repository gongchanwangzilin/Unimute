package dev.unimute.boot.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 窗口标题的日志策略：<b>首次带因、之后只在状态变化时打、收尾一行汇总</b>。
 *
 * <p>实测缺陷：一次启动刷了 40 行同因的 {@code UI_BRAND_TITLE_FAILED}（两行/秒、持续 20 秒），
 * 而同一次启动里还有 {@code entrypoints failed}、{@code GAP REGISTRY_SLOT_UNSUPPORTED}、崩溃首帧
 * 这些真正要命的信息——40 行同因噪声把真信号埋掉了。重试逻辑本身没错，错的是把每次重试都写进日志。
 */
class WindowTitleLogPolicyTest {

    private static List<String> lines(WindowTitle.TitleReport report, ByteArrayOutputStream buffer) {
        report.summary("Unimute dev (1.20.1)", false, "last");
        return buffer.toString(StandardCharsets.UTF_8).lines().filter(line -> !line.isBlank()).toList();
    }

    @Test
    void identicalFailuresArePrintedOnceAndCounted() {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WindowTitle.TitleReport report = new WindowTitle.TitleReport(
                new PrintStream(buffer, true, StandardCharsets.UTF_8));
        for (int attempt = 0; attempt < 40; attempt++) {
            report.attempt();
            report.defect("UI_BRAND_TITLE_FAILED", "windowHandle=-",
                    "类不在运行期 classpath 上: net.minecraft.client.Minecraft");
        }
        List<String> lines = lines(report, buffer);
        long failures = lines.stream().filter(line -> line.startsWith("UNIMUTE_TITLE failed")).count();
        assertEquals(1, failures, "同因只许打一行: " + lines);
        assertTrue(lines.stream().anyMatch(line -> line.contains("attempts=40")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("suppressedSameReason=39")),
                "被压掉的条数要在收尾行里可数: " + lines);
    }

    @Test
    void aChangedReasonIsPrintedAgain() {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WindowTitle.TitleReport report = new WindowTitle.TitleReport(
                new PrintStream(buffer, true, StandardCharsets.UTF_8));
        report.attempt();
        report.defect("UI_BRAND_TITLE_FAILED", "windowHandle=-", "类不在运行期 classpath 上: net.minecraft.client.Minecraft");
        report.attempt();
        report.defect("UI_BRAND_TITLE_FAILED", "windowHandle=-", "方法不存在: net.minecraft.client.Minecraft#getWindow");
        List<String> lines = lines(report, buffer);
        long failures = lines.stream().filter(line -> line.startsWith("UNIMUTE_TITLE failed")).count();
        assertEquals(2, failures, "原因变了就是新状态，必须再打一行: " + lines);
    }

    @Test
    void successKeepsTheSetLineWheneverItHappens() {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WindowTitle.TitleReport report = new WindowTitle.TitleReport(
                new PrintStream(buffer, true, StandardCharsets.UTF_8));
        report.attempt();
        report.defect("UI_BRAND_TITLE_FAILED", "windowHandle=-", "类不在运行期 classpath 上: net.minecraft.client.Minecraft");
        report.attempt();
        report.set("Unimute dev (1.20.1)", 42L);
        report.summary("Unimute dev (1.20.1)", true, null);
        String out = buffer.toString(StandardCharsets.UTF_8);
        assertTrue(out.contains("UNIMUTE_TITLE set brand=Unimute dev (1.20.1) windowHandle=42"), out);
        assertTrue(out.contains("result=set"), "收尾要写成功: " + out);
        assertTrue(out.contains("attempts=2"), out);
    }
}
