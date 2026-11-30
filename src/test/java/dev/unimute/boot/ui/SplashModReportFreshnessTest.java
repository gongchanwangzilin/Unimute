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

    /** 与写方 {@code LoadReport#putRunIdentity} 同一个取法：测试自己算，避免把产品里的常量抄一遍。 */
    private static long jvmStartedAtMillis() {
        return ProcessHandle.current().info().startInstant()
                .map(java.time.Instant::toEpochMilli).orElse(-1L);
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
            // 本次产出的报告带 run 身份（pid + JVM 启动时刻），与写方同一套写法：
            // 判「是不是本轮」只看这个身份，不看文件修改时间。
            Files.writeString(gameDirectory.resolve(SplashMods.REPORT_FILE),
                    "{\"run\":{\"pid\":" + ProcessHandle.current().pid()
                            + ",\"jvmStartedAtMillis\":" + jvmStartedAtMillis() + "},"
                            + "\"artifacts\":[{\"name\":\"jade-fabric-1.0.jar\",\"loader\":\"FABRIC\","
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

    /**
     * 文件很新、但不是本进程写的 —— 必须判 stale。
     *
     * <p>实测缺陷的真身：四次启动里三次读到上一轮的逐件状态。按「修改时间 ≥ 启动时刻」判时，
     * 只要中间有一步碰过那个文件（复制夹具、打包、同步盘），旧账就被当成新账。
     * 判据改成报告里的 run 身份之后，这个用例把那条错路钉住：**新时间不等于本轮**。
     */
    @Test
    void freshFileFromAnotherRunIsStillStale(@TempDir Path gameDirectory) throws Exception {
        Path report = gameDirectory.resolve(SplashMods.REPORT_FILE);
        Files.writeString(report,
                "{\"run\":{\"pid\":" + (ProcessHandle.current().pid() + 1)
                        + ",\"jvmStartedAtMillis\":" + jvmStartedAtMillis() + "},"
                        + "\"artifacts\":[{\"name\":\"jade-fabric-1.0.jar\",\"loader\":\"FABRIC\","
                        + "\"verdict\":\"FULLY_EFFECTIVE\",\"details\":[]}]}",
                StandardCharsets.UTF_8);
        // 文件时间是「现在」——按旧的判据这份会被当成本轮写的。
        Files.setLastModifiedTime(report, FileTime.fromMillis(System.currentTimeMillis()));

        Path solmaid = jarFor(gameDirectory, "solmaid-fabric-1.0.jar");
        String out = run(gameDirectory, List.of(solmaid));

        assertTrue(out.contains("report=stale"), "别的进程写的报告，文件再新也是旧账: " + out);
        assertTrue(out.contains("code=REPORT_STALE"), out);
        assertTrue(!out.contains("mod=jade"), "旧账里的制品名不许贴到这一次: " + out);

        assertTrue(ProcessHandle.current().pid() + 1 > 0, "pid 偏移只是为了让身份不同");
    }
}
