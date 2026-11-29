package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.failure.LoadReport;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 摘要行的 {@code path=} 与 {@code landing=} 两栏：说明**这一行是谁算的**、以及**落地到底做没做**。
 *
 * <p>只有 {@code path} 的话，读的人仍可能把 {@code registered=0} 读成「扫描到 0 个」而不是
 * 「落地还没发生」；{@code landing=pending} 就是一句自证的话。所以两栏必须同时在，且不许互相串。
 *
 * <p>两处投影一起验：日志那一行与 {@code unimute-report.json} 里都要有这两个字段——只在日志里加，
 * 文件与日志就又成了两份事实。
 */
class SummaryRouteLandingTest {

    @Test
    void gamePathSaysGameAndPending() {
        RegistryBridge.Summary game = RegistryBridge.survey(
                List.of(), List.of(), RegistryBridge.Route.GAME, RegistryBridge.Landing.PENDING);

        assertTrue(game.line().endsWith("path=game landing=pending"), "游戏内路径必须自证「还没落地」: " + game.line());
        assertFalse(game.line().contains("path=cli"), "两栏不许互相串: " + game.line());
        assertFalse(game.line().contains("landing=done"), "游戏内路径此刻不该说落地已完成: " + game.line());
    }

    @Test
    void commandLinePathSaysCliAndDone() {
        RegistryBridge.Summary cli = RegistryBridge.survey(
                List.of(), List.of(), RegistryBridge.Route.CLI, RegistryBridge.Landing.DONE);

        assertTrue(cli.line().endsWith("path=cli landing=done"), "命令行路径跑过完整绑定与落地: " + cli.line());
        assertFalse(cli.line().contains("path=game"), "两栏不许互相串: " + cli.line());
        assertFalse(cli.line().contains("landing=pending"), "命令行路径不该说落地还没做: " + cli.line());
    }

    /** 七项计数仍是同一行、同一处，两栏只是追加在末尾——行的前半段不许因为加了标记而变形。 */
    @Test
    void numbersStayInFrontOfTheTwoMarkers() {
        RegistryBridge.Summary summary = RegistryBridge.survey(
                List.of(), List.of(), RegistryBridge.Route.GAME, RegistryBridge.Landing.PENDING);
        String line = summary.line();

        assertTrue(line.startsWith("registry scanned=0 matched=0 blocked=0 executable=0 unmatched=0 registered=0 ids="),
                "七个计数项必须原样留在前面: " + line);
    }

    /** 文件与日志是同一对象的两处投影：`path`/`landing` 必须同时出现在 JSON 里。 */
    @Test
    void reportFileCarriesTheSameTwoFields(@TempDir Path directory) throws IOException {
        RegistryBridge.Summary survey = RegistryBridge.survey(
                List.of(), List.of(), RegistryBridge.Route.GAME, RegistryBridge.Landing.PENDING);
        HostLauncher.writeReport(
                List.of("--gameDir", directory.toString()),
                LoadReport.empty(),
                Set.of(),
                line -> {},
                LoadReportWriter.Phase.LOADED,
                survey);

        JsonNode root = new ObjectMapper()
                .readTree(Files.readString(directory.resolve(LoadReportWriter.FILE_NAME), StandardCharsets.UTF_8));
        assertEquals("loaded", root.path("phase").asText(), "时机标记也要在: " + root);
        assertEquals("game", root.path("path").asText(), "文件里的 path 必须与日志那一行同源: " + root);
        assertEquals("pending", root.path("landing").asText(), "文件里的 landing 必须与日志那一行同源: " + root);
    }

    /** 不带摘要的写入不许编两个值：读的人要能看出「这一份没带上它们」。 */
    @Test
    void reportWithoutSurveyDoesNotInventTheTwoFields(@TempDir Path directory) throws IOException {
        HostLauncher.writeReport(
                List.of("--gameDir", directory.toString()),
                LoadReport.empty(),
                Set.of(),
                line -> {},
                LoadReportWriter.Phase.EXITED);

        JsonNode root = new ObjectMapper()
                .readTree(Files.readString(directory.resolve(LoadReportWriter.FILE_NAME), StandardCharsets.UTF_8));
        assertTrue(root.path("path").isMissingNode(), "没带摘要就不许写 path，更不许猜一个: " + root);
        assertTrue(root.path("landing").isMissingNode(), "没带摘要就不许写 landing: " + root);
    }
}
