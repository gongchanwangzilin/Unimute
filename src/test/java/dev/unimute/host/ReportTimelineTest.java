package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.failure.LoadReport;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 报告与摘要行的**时机**：玩家关窗口、强杀、崩在中途，报告也必须在。
 *
 * <p>以前只有一份，写在 {@code seamedRun} 之后——也就是游戏主循环退出之后。玩家被启动器超时杀掉、
 * 或者直接关窗口，那一份永远不会存在。而报告正是「缺口是债、必须看得见」那条要求的载体，
 * 玩家杀进程就什么都没有，等于这条要求从来没生效过。
 *
 * <p>三个时机各一条用例，另加一条「摘要行与文件是同一个对象的两个投影」——那条防的是
 * 「界面说 0 项、文件里 3 条」这类裂缝。
 */
class ReportTimelineTest {

    private static final String GAME_DIR = "--gameDir";

    @BeforeEach
    void freshState() {
        // 同一个 JVM 里别的用例类也会发布报告来源；先清一遍，免得自己的断言建在别人的状态上。
        LoadReportHandle.reset();
        RegistryBridge.reset();
    }

    @AfterEach
    void clearReportHandle() {
        LoadReportHandle.reset();
        RegistryBridge.reset();
    }

    /** ① 加载阶段一结束（主循环未进入）就有文件，且标的是 {@code phase=loaded}。 */
    @Test
    void reportExistsAsSoonAsTheLoadPhaseEnds(@TempDir Path directory) throws IOException {
        List<String> ledger = new ArrayList<>();
        HostLauncher.writeReport(
                args(directory), LoadReport.empty(), Set.of(), ledger::add, LoadReportWriter.Phase.LOADED);

        Path file = directory.resolve(LoadReportWriter.FILE_NAME);
        assertTrue(Files.isRegularFile(file), "加载阶段结束时就该有报告，否则玩家一杀进程就什么都没有");
        assertEquals("loaded", phaseOf(file), "这一刻的文件必须标 phase=loaded，读的人才分得清是哪一段");
        assertTrue(ledger.stream().anyMatch(line -> line.contains("phase=loaded")), "台账要写出这一次是哪个时机: " + ledger);
    }

    /** ② 主循环正常返回之后刷新同一份文件，标 {@code phase=exited}；仍然只有一个文件、同一个对象。 */
    @Test
    void exitPhaseRefreshesTheSameFile(@TempDir Path directory) throws IOException {
        LoadReport report = LoadReport.empty();
        HostLauncher.writeReport(args(directory), report, Set.of(), line -> {}, LoadReportWriter.Phase.LOADED);
        HostLauncher.writeReport(args(directory), report, Set.of(), line -> {}, LoadReportWriter.Phase.EXITED);

        Path file = directory.resolve(LoadReportWriter.FILE_NAME);
        assertEquals("exited", phaseOf(file), "第二份要覆盖同一份文件并标 phase=exited");
        assertEquals(
                report.artifacts().size(),
                new ObjectMapper().readTree(Files.readString(file, StandardCharsets.UTF_8)).path("artifacts").size(),
                "刷新不许换对象：文件的制品行必须还是那份 LoadReport");
    }

    /** ③ 进程被强杀：钩子体只做「写已有对象」，写出 {@code phase=shutdown}。 */
    @Test
    void shutdownHookWritesWhenTheExitNeverHappened(@TempDir Path directory) throws IOException {
        LoadReportHandle.publish(() -> LoadReport.empty());
        AtomicBoolean exited = new AtomicBoolean(false);
        List<String> ledger = new ArrayList<>();
        HostLauncher.writeOnShutdown(args(directory), Set.of(), ledger::add, exited);

        Path file = directory.resolve(LoadReportWriter.FILE_NAME);
        assertTrue(Files.isRegularFile(file), "强杀路径也必须留下报告");
        assertEquals("shutdown", phaseOf(file), "最后一份要标 phase=shutdown，别让读的人以为是正常退出");
        assertTrue(ledger.stream().anyMatch(line -> line.contains("phase=shutdown")), "台账要留着这一笔: " + ledger);
    }

    /** ③的反面：正常退出已经写过第二份，钩子不许再改文件——否则「最后写的是谁」就被钩子篡改了。 */
    @Test
    void shutdownHookStaysQuietWhenTheExitWasWritten(@TempDir Path directory) throws IOException {
        LoadReportHandle.publish(() -> LoadReport.empty());
        HostLauncher.writeReport(
                args(directory), LoadReport.empty(), Set.of(), line -> {}, LoadReportWriter.Phase.EXITED);
        HostLauncher.writeOnShutdown(args(directory), Set.of(), line -> {}, new AtomicBoolean(true));

        assertEquals("exited", phaseOf(directory.resolve(LoadReportWriter.FILE_NAME)),
                "第二份写过之后，钩子不许把它改成 shutdown");
    }

    /**
     * 摘要行与文件是同一个对象的两个投影：行里的数来自 {@link RegistryBridge.Summary}，
     * 文件里的制品行来自 {@link LoadReport}；两处都不许各自再算一遍。
     */
    @Test
    void summaryLineIsTheOneThatWasRemembered(@TempDir Path directory) throws IOException {
        RegistryBridge.Summary survey = RegistryBridge.survey(
                List.of(), List.of(), RegistryBridge.Route.CLI, RegistryBridge.Landing.DONE);
        RegistryBridge.remember(survey);

        assertEquals(survey.line(), RegistryBridge.summaryLine().orElseThrow(),
                "记住哪一行，读出来就必须是哪一行");
        String line = RegistryBridge.summaryLine().orElseThrow();
        for (String field : List.of("scanned=", "matched=", "blocked=", "executable=", "unmatched=", "registered=", "ids=")) {
            assertTrue(line.contains(field), "七项同行，缺一项就是把「没注册」与「我们没认出来」混成一个数: " + line);
        }

        LoadReportHandle.reset();
        LoadReportHandle.publish(() -> LoadReport.empty());
        HostLauncher.writeReport(args(directory), LoadReport.empty(), Set.of(), line2 -> {}, LoadReportWriter.Phase.LOADED);
        assertEquals(
                LoadReport.empty().artifacts().size(),
                new ObjectMapper()
                        .readTree(Files.readString(directory.resolve(LoadReportWriter.FILE_NAME), StandardCharsets.UTF_8))
                        .path("artifacts")
                        .size(),
                "文件里的制品数必须与写进去的那份 LoadReport 一致，不许各算一份");
    }

    private static List<String> args(Path directory) {
        return List.of(GAME_DIR, directory.toString());
    }

    private static String phaseOf(Path file) throws IOException {
        JsonNode root = new ObjectMapper().readTree(Files.readString(file, StandardCharsets.UTF_8));
        return root.path("phase").asText();
    }
}
