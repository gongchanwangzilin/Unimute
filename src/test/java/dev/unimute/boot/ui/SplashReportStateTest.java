package dev.unimute.boot.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code report=} 必须是三态：{@code this-run} / {@code stale} / {@code none}。
 *
 * <p>为什么不能合成一个布尔：合起来之后「本次统计还没写完」与「这台机器从来没写过报告」在日志里是同一个字，
 * 而这两件事的下一步完全不同——前者等一等就有了，后者说明宿主根本没走到写报告那一步。
 * 玩家那一栏同理：不是本次写的，就不许摆一个看起来像结论的汇总（上一次的数字会被当成这一次的）。
 */
class SplashReportStateTest {

    /**
     * 本次启动写的报告：带 run 身份（pid + JVM 启动时刻）。
     *
     * <p>判「是不是本轮」只看这个身份、不看修改时间——修改时间答「新不新」，我们要的是「谁写的」。
     */
    private static String thisRunReportJson() {
        long started = ProcessHandle.current().info().startInstant()
                .map(java.time.Instant::toEpochMilli).orElse(-1L);
        return "{\"run\":{\"pid\":" + ProcessHandle.current().pid()
                + ",\"jvmStartedAtMillis\":" + started + "},"
                + "\"artifacts\":[{\"name\":\"jade-fabric-1.0.jar\","
                + "\"loader\":\"FABRIC\",\"verdict\":\"FULLY_EFFECTIVE\",\"details\":[]}]}";
    }

    /** 上一次启动写的报告：run 身份属于别的进程（这里用一个不可能相等的 pid）。 */
    private static final String REPORT_JSON = "{\"run\":{\"pid\":1,\"jvmStartedAtMillis\":1},"
            + "\"artifacts\":[{\"name\":\"jade-fabric-1.0.jar\","
            + "\"loader\":\"FABRIC\",\"verdict\":\"FULLY_EFFECTIVE\",\"details\":[]}]}";

    private static String run(Path gameDirectory, List<Path> jars, Consumer<Path> beforeBegin) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (BootProgress progress = BootProgress.headless(
                new PrintStream(buffer, true, StandardCharsets.UTF_8))) {
            beforeBegin.accept(gameDirectory);
            progress.begin(gameDirectory, jars);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }

    private static Path jar(Path directory, String name) throws Exception {
        Path jar = directory.resolve(name);
        Files.writeString(jar, "stub", StandardCharsets.UTF_8);
        return jar;
    }

    @Test
    void noReportAtAllIsNoneNotStale(@TempDir Path gameDirectory) throws Exception {
        Path mod = jar(gameDirectory, "solmaid-fabric-1.0.jar");
        String out = run(gameDirectory, List.of(mod), ignored -> { });

        assertTrue(out.contains("report=none"), "盘上没有报告时必须写 none，而不是 stale: " + out);
        assertTrue(out.contains("code=REPORT_PENDING"), "缺报告的状态码要与「上一次留下的」分开: " + out);
        assertTrue(out.contains("本次统计还没开始写"), "盘上根本没有报告时，人话要说「还没开始写」: " + out);
    }

    @Test
    void lastRunsReportIsStaleAndNotShownAsThisRunsTally(@TempDir Path gameDirectory) throws Exception {
        Path report = gameDirectory.resolve(SplashMods.REPORT_FILE);
        Files.writeString(report, REPORT_JSON, StandardCharsets.UTF_8);
        Files.setLastModifiedTime(report, FileTime.fromMillis(System.currentTimeMillis() - 3_600_000L));
        Path mod = jar(gameDirectory, "solmaid-fabric-1.0.jar");

        String out = run(gameDirectory, List.of(mod), ignored -> { });

        assertTrue(out.contains("report=stale"), "上一次留下的报告要给 stale: " + out);
        assertTrue(out.contains("code=REPORT_STALE"), out);
        assertTrue(out.contains("本次统计还没写完"), "stale 时人话要说「还没写完（已忽略）」: " + out);
        assertFalse(out.contains("mod=jade-fabric-1.0.jar"),
                "上一次的制品名不许贴到这一次的逐件行上: " + out);
    }

    @Test
    void reportWrittenByThisRunIsCountedAsThisRun(@TempDir Path gameDirectory) throws Exception {
        Path mod = jar(gameDirectory, "jade-fabric-1.0.jar");
        // 先建 BootProgress（launchedAt 在构造时落定），再写报告 —— 这样它确实是「本次写的」。
        String out = run(gameDirectory, List.of(mod), directory -> {
            try {
                Files.writeString(directory.resolve(SplashMods.REPORT_FILE), thisRunReportJson(), StandardCharsets.UTF_8);
            } catch (java.io.IOException failed) {
                throw new java.io.UncheckedIOException("写报告失败", failed);
            }
        });

        assertTrue(out.contains("report=this-run"), "本次写出来的报告要认成本次: " + out);
        assertTrue(out.contains("mod=jade-fabric-1.0.jar"), "本次的报告里那一件要出现在逐件行: " + out);
        assertFalse(out.contains("本次统计还没"), "本次已写完就不该再写「还没写完」: " + out);
        assertEquals(1, out.lines().filter(line -> line.contains("UNIMUTE_PROGRESS mods-summary=")).count(),
                "汇总行只该有一行: " + out);
    }
}
