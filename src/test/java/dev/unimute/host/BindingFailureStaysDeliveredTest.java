package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.Attribution;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.LoadReport;
import dev.unimute.failure.Refusals;
import dev.unimute.ir.UmIr;
import dev.unimute.report.GapNotice;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 绑定阶段的失败（同模组重复注册 / 重复订阅 / 重复客户端钩子）不许走「没进运行期」那条通道。
 *
 * <h2>修的是什么</h2>
 *
 * <p>这些失败一度被塞进 {@code partialRefusals}，而那条通道的每一行都是 {@code REFUSED}；
 * 写盘前的不变式 {@code requireRefusedNotDelivered} 见到「REFUSED 且已交付」直接抛，于是
 * <b>任何有重复注册的模组都会把整场启动打成 {@code EXIT=3}「加载器崩了」</b>——真因只是模组自己写重了一条。
 * 这些制品此刻早已进运行期（类加载器建好、入口点登记），正确的一栏是「已交付 + 部分生效」。
 *
 * <h2>两条用例互为反面</h2>
 *
 * <ol>
 *   <li>正例：走 {@link LoadReportWriter#bindingFailures} 之后报表写得出来，那一件是
 *       {@code PARTIALLY_EFFECTIVE}，缺口在台账里、玩家那一行也在；</li>
 *   <li>反例：同一条失败如果仍按老路走 {@code refused(...)} 再写盘，**必在落盘前抛**——
 *       这条用例证明的正是「修之前必红」，也把「以后有人再改回去」挡在这里。</li>
 * </ol>
 */
class BindingFailureStaysDeliveredTest {

    private static final String MOD_ID = "create";
    private static final String FILE = "create-1.20.1.jar";

    @Test
    void duplicateRegistrationIsPartiallyEffectiveAndStillWritesTheReport(@TempDir Path directory) throws IOException {
        UmIr.Mod create = mod(MOD_ID, FILE);
        List<Path> jars = List.of(directory.resolve(FILE));
        LoadReport delivered = LoadReportWriter.delivered(
                List.of(create),
                List.of(),
                List.of(new PendingEntrypoints.EntrypointOutcome(
                        MOD_ID, "INIT", "com.example.Create#onInitialize()V",
                        PendingEntrypoints.EntrypointOutcome.State.RAN, null)),
                List.of());
        assertEquals(
                LoadReport.Verdict.FULLY_EFFECTIVE,
                delivered.artifacts().get(0).verdict(),
                "前置事实：入口点跑过、没有缺口时这一件是完全生效的: " + delivered.artifacts().get(0));

        LoadReportWriter.BindFailures merged =
                LoadReportWriter.bindingFailures(delivered, List.of(duplicateRegistration()), List.of(create), jars);

        assertEquals(List.of(), merged.unattached(), "这条失败点名了制品，必须挂得上去: " + merged.unattached());
        LoadReport.Artifact artifact = merged.report().artifacts().get(0);
        assertEquals(
                LoadReport.Verdict.PARTIALLY_EFFECTIVE,
                artifact.verdict(),
                "进了运行期又有项没生效 = 部分生效；写成 REFUSED 就是把「已交付」记成「没进运行期」: " + artifact.details());
        assertTrue(
                artifact.details().stream().anyMatch(detail -> Refusals.REGISTRY_DUPLICATE.equals(detail.code())
                        && detail.status() == LoadReport.StepStatus.GAP
                        && detail.kind() == LoadReport.Kind.GAP),
                "失败要作为缺口明细挂在同一行上（码原样保留）: " + artifact.details());

        List<String> ledger = new ArrayList<>();
        Optional<Path> written = LoadReportWriter.write(
                merged.report(), Set.of(MOD_ID), directory, ledger::add);

        assertTrue(written.isPresent(), "修之前这里抛 IllegalStateException（EXIT=3），现在必须真的写出文件: " + ledger);
        LoadReport roundTrip = LoadReport.fromJson(
                Files.readString(directory.resolve(LoadReportWriter.FILE_NAME), StandardCharsets.UTF_8));
        assertEquals(
                LoadReport.Verdict.PARTIALLY_EFFECTIVE,
                roundTrip.artifacts().get(0).verdict(),
                "落盘与内存里必须是同一个结论");
        assertTrue(
                merged.report().abandonedLines().stream()
                        .anyMatch(line -> line.contains(Refusals.REGISTRY_DUPLICATE)),
                "缺口台账（启动摘要的 abandoned 一节）里要看得到这条: " + merged.report().abandonedLines());
        GapNotice.Row notice = GapNotice.notices(merged.report()).stream()
                .filter(row -> row.artifact().equals(MOD_ID))
                .findFirst()
                .orElseThrow(() -> new AssertionError("玩家那一行必须出现: " + merged.report().artifacts()));
        assertTrue(
                notice.line().contains("还能玩"),
                "玩家看到的是「少了 N 项、还能玩」，不是「整个没加载」: " + notice.line());
    }

    @Test
    void theSameFailureThroughTheRefusedChannelDiesBeforeAnythingIsWritten(@TempDir Path directory) {
        UmIr.Mod create = mod(MOD_ID, FILE);
        List<Path> jars = List.of(directory.resolve(FILE));
        List<String> ledger = new ArrayList<>();

        LoadReport refused = LoadReportWriter.refused(List.of(duplicateRegistration()), List.of(create), jars);

        IllegalStateException thrown = assertThrows(
                IllegalStateException.class,
                () -> LoadReportWriter.write(refused, Set.of(MOD_ID), directory, ledger::add),
                "老路（把已交付制品写成 REFUSED）必须继续抛——这就是修之前那次 EXIT=3 的现场");

        assertTrue(thrown.getMessage().contains(MOD_ID), "证据要点名是哪一件: " + thrown.getMessage());
        assertFalse(Files.exists(directory.resolve(LoadReportWriter.FILE_NAME)),
                "不变式在落盘之前拦下：不一致的报表一个字节都不许存在");
        assertTrue(ledger.isEmpty(), "也不许被降级成一行台账就算了: " + ledger);
    }

    /** 一条真实的重复注册失败：码、条款、归因三样都按产品路径上的形态给。 */
    private static LoadRefusal duplicateRegistration() {
        return new LoadRefusal(
                Refusals.REGISTRY_DUPLICATE,
                MOD_ID,
                "CLS-022",
                "模组 create 自己把 minecraft:item 的 example:widget 注册了两次：后一处来自 Widget.java:42",
                new Attribution.SingleModArtifact(
                        MOD_ID, "fabric.mod.json / mixins[0]", List.of("Widget.java:42")),
                false);
    }

    private static UmIr.Mod mod(String modId, String fileName) {
        return new UmIr.Mod(
                UmIr.VERSION,
                "fabric",
                UmIr.Side.BOTH,
                new UmIr.Artifact(fileName, "0".repeat(63) + "1", 512L),
                new UmIr.Identity(modId, "1.0.0", modId),
                List.of(),
                List.of(),
                List.of(),
                List.of());
    }
}
