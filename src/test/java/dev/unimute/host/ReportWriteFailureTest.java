package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LoadReport;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 「报告写不出来不许让启动失败」这条语义，以及它必须留痕。
 *
 * <p>为什么这条语义值得一条用例：报告发生在游戏跑完之后，写盘失败（目录不可建、磁盘满、路径被占用）
 * 与「这次加载生效了什么」毫无关系。让它抛就等于用一份辅助文件换掉一次成功启动。
 * 但它也不许静默——不写报告这件事没人看得见的话，验收脚本会把「没有报表」读成「没有放弃任何东西」。
 *
 * <p>不可写路径的造法用「父路径是一个普通文件」：{@code createDirectories} 在所有平台都会因此失败，
 * 不依赖 POSIX 权限位，也不会在 CI 上因为以 root 运行而失效。
 */
class ReportWriteFailureTest {

    private static final String REPORT = LoadReportWriter.FILE_NAME;

    @Test
    void unwritableGameDirIsARecordedLineNotAnAbort(@TempDir Path directory) throws IOException {
        Path blocked = Files.createFile(directory.resolve("not-a-directory"));
        LoadReport report = new LoadReport(List.of(new LoadReport.Artifact(
                "sodium",
                LoadReport.Loader.FABRIC,
                LoadReport.Verdict.FULLY_EFFECTIVE,
                List.of(new LoadReport.Detail(
                        LoadReport.Kind.INJECTION,
                        "net.minecraft.client.Minecraft#tick()V",
                        LoadReport.StepStatus.APPLIED,
                        null,
                        "已改写一条指令")))));
        List<String> ledger = new ArrayList<>();

        Optional<Path> written = LoadReportWriter.write(report, Set.of("sodium"), blocked, ledger::add);

        assertTrue(written.isEmpty(), "写不出来时不许假装写成功");
        assertEquals(1, ledger.size(), "失败必须留下恰好一行台账: " + ledger);
        String line = ledger.get(0);
        assertTrue(line.contains(HostFailure.REPORT_WRITE_FAILED), "那一行必须带码，不许只写人话: " + line);
        assertTrue(
                line.contains(blocked.resolve(REPORT).toAbsolutePath().toString()),
                "那一行必须写出目标路径，否则没人知道它想写到哪儿: " + line);
        assertTrue(line.contains("reason="), "那一行必须写出原因: " + line);
        assertFalse(Files.exists(blocked.resolve(REPORT)), "父路径是文件，目标文件不可能存在");
    }

    @Test
    void absentGameDirSkipsTheWriteAndSaysSo(@TempDir Path directory) {
        assertTrue(
                LoadReportWriter.gameDirOf(List.of("--username", "Player", "--version", "1.20.1")).isEmpty(),
                "没有 --gameDir 就是没有：不猜 \".\"，也不替玩家造一个目录");
        assertTrue(LoadReportWriter.gameDirOf(List.of("--gameDir")).isEmpty(), "旗标后面没有值也是缺席");
        assertTrue(LoadReportWriter.gameDirOf(List.of("--gameDir", "  ")).isEmpty(), "空白值等于缺席");

        List<String> ledger = new ArrayList<>();
        HostLauncher.writeReport(List.of("--username", "Player"), LoadReport.empty(), Set.of(), ledger::add);

        assertEquals(1, ledger.size(), "拿不到 gameDir 必须留一行台账，否则「没写报表」没人看得见: " + ledger);
        assertTrue(
                ledger.get(0).contains(HostFailure.REPORT_GAME_DIR_ABSENT),
                "那一行必须带码: " + ledger.get(0));
        assertFalse(Files.exists(directory.resolve(REPORT)), "拿不到 gameDir 时一个文件都不许落在别处");
    }

    @Test
    void gameDirFromPassThroughArgumentsIsUsedAsIs(@TempDir Path directory) {
        Path gameDir = directory.resolve("run");
        assertEquals(
                Optional.of(gameDir),
                LoadReportWriter.gameDirOf(List.of("--username", "Player", "--gameDir", gameDir.toString())),
                "取法与 UnimuteEntry 一致：第一个 --gameDir 后面那一项，原样取，不改不补");
    }

    @Test
    void absentGameDirIsNotAReasonToAbortTheLaunch(@TempDir Path directory) {
        Path gameDir = directory.resolve("run");

        HostLauncher.writeReport(
                List.of("--gameDir", gameDir.toString()),
                LoadReport.empty(),
                Set.of(),
                line -> assertTrue(line.startsWith("report-write ok"), "有 gameDir 时必须真的写: " + line));

        assertTrue(
                Files.exists(gameDir.resolve(REPORT)),
                "写完必须能在这个路径上找到 " + REPORT + "（目录由 writeJson 建，不许由调用方代建）");
    }
}
