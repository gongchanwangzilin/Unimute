package dev.unimute.boot.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code UNIMUTE_PROGRESS mod=} 必须说「本次跑的是谁」。
 *
 * <p>实测缺陷：逐件跑的时候这一行报的是上一件——跑 solmaid 写 {@code mod=jade}，跑 Jade 写 {@code mod=krypton}。
 * 根因是它读盘上那份 {@code unimute-report.json}，而那份是<b>上一次</b>启动写的。
 * 日志与事实不一致是这一天最该断根的一类，所以这里钉两条：本次的 jar 必须出现在这一行里；两次不同制品必须不同。
 */
class SplashModReportFreshnessTest {

    private static String run(Path gameDirectory, List<Path> jars) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (BootProgress progress = BootProgress.headless(
                new PrintStream(buffer, true, StandardCharsets.UTF_8))) {
            progress.begin(gameDirectory, jars);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }

    private static Path jarFor(Path directory, String name) throws Exception {
        Path jar = directory.resolve(name);
        Files.writeString(jar, "stub", StandardCharsets.UTF_8);
        return jar;
    }

    @Test
    void staleReportDoesNotRenameThisRunsArtifact(@TempDir Path gameDirectory) throws Exception {
        Path report = gameDirectory.resolve(SplashMods.REPORT_FILE);
        Files.writeString(report,
                "{\"artifacts\":[{\"name\":\"jade-fabric-1.0.jar\",\"loader\":\"FABRIC\","
                        + "\"verdict\":\"FULLY_EFFECTIVE\",\"details\":[]}]}",
                StandardCharsets.UTF_8);
        Files.setLastModifiedTime(report, FileTime.fromMillis(System.currentTimeMillis() - 3_600_000L));

        Path solmaid = jarFor(gameDirectory, "solmaid-fabric-1.0.jar");
        String out = run(gameDirectory, List.of(solmaid));

        assertTrue(out.contains("mod=solmaid-fabric-1.0.jar"), "本次的制品必须出现在这一行: " + out);
        assertTrue(out.contains("report=stale"), "上一次留下的报告要明确标成 stale: " + out);
        assertTrue(out.contains("code=REPORT_STALE"), "状态码要说明为什么是 UNKNOWN: " + out);
        assertTrue(!out.contains("mod=jade"), "不许把上一次的制品名贴到这一次: " + out);
    }

    @Test
    void twoConsecutiveRunsReportDifferentArtifacts(@TempDir Path gameDirectory) throws Exception {
        Path jade = jarFor(gameDirectory, "jade-fabric-1.0.jar");
        Path solmaid = jarFor(gameDirectory, "solmaid-fabric-1.0.jar");

        String first = run(gameDirectory, List.of(jade));
        String second = run(gameDirectory, List.of(solmaid));

        String firstMod = first.lines().filter(line -> line.contains("UNIMUTE_PROGRESS mod="))
                .findFirst().orElseThrow();
        String secondMod = second.lines().filter(line -> line.contains("UNIMUTE_PROGRESS mod="))
                .findFirst().orElseThrow();
        assertTrue(firstMod.contains("mod=jade-fabric-1.0.jar"), firstMod);
        assertTrue(secondMod.contains("mod=solmaid-fabric-1.0.jar"), secondMod);
        assertNotEquals(firstMod, secondMod, "两次不同制品的装载，mod= 必须不同");
    }

    @Test
    void reportWrittenByThisRunIsUsedForTheState(@TempDir Path gameDirectory) throws Exception {
        Path jade = jarFor(gameDirectory, "jade-fabric-1.0.jar");
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (BootProgress progress = BootProgress.headless(
                new PrintStream(buffer, true, StandardCharsets.UTF_8))) {
            // 先构造（记下本次启动时刻），再写报告：这份才算“本次产出的”。
            Files.writeString(gameDirectory.resolve(SplashMods.REPORT_FILE),
                    "{\"artifacts\":[{\"name\":\"jade-fabric-1.0.jar\",\"loader\":\"FABRIC\","
                            + "\"verdict\":\"PARTIALLY_EFFECTIVE\",\"details\":[]}]}",
                    StandardCharsets.UTF_8);
            progress.begin(gameDirectory, List.of(jade));
        }
        String out = buffer.toString(StandardCharsets.UTF_8);
        assertTrue(out.contains("report=this-run"), out);
        assertTrue(out.contains("state=PARTIAL"), "本次报告里的结论要真的用上: " + out);
        assertEquals(1, out.lines().filter(line -> line.contains("UNIMUTE_PROGRESS mod=")).count(),
                "一件制品一行，不许按报告里的条数重复: " + out);
    }
}
