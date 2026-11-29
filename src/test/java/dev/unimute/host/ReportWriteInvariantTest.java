package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.Attribution;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.LoadReport;
import dev.unimute.failure.Refusals;
import dev.unimute.inject.InjectionEngine;
import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 报表写出的两条硬判据：
 *
 * <ol>
 *   <li><b>{@code REFUSED} 严格等于「没进运行期」</b>：写 {@code REFUSED} 而该制品其实被交给了加载器，
 *       直接抛，且在落盘之前抛——不一致的报表一个字节都不许存在；</li>
 *   <li><b>制品行的 {@code name} 是模组 id</b>（不是 jar 文件名），被拒的制品也必须占一行，
 *       并且真的以 {@code artifacts[]} 的形状落进 {@code <gameDir>/unimute-report.json}。</li>
 * </ol>
 *
 * <p>为什么两条要一起验：只验「落盘成功」会放过一份字段全错的报表；只验「抛」会放过一条永远抛不到的不变式
 * （被拒那一路根本没有制品进运行期）。两条对照着看，才知道这个文件既写得出来、也写不错。
 */
class ReportWriteInvariantTest {

    private static final String REPORT = LoadReportWriter.FILE_NAME;

    @Test
    void refusedArtifactThatWasDeliveredIsRejectedBeforeAnythingIsWritten(@TempDir Path directory) throws IOException {
        LoadReport report = new LoadReport(List.of(new LoadReport.Artifact(
                "sodium",
                LoadReport.Loader.FABRIC,
                LoadReport.Verdict.REFUSED,
                List.of(new LoadReport.Detail(
                        LoadReport.Kind.ARTIFACT,
                        "sodium",
                        LoadReport.StepStatus.REFUSED,
                        Refusals.MOD_METADATA_MISSING,
                        "制品缺少可判定的加载器元数据")))));
        List<String> ledger = new ArrayList<>();

        IllegalStateException thrown = assertThrows(
                IllegalStateException.class,
                () -> LoadReportWriter.write(report, Set.of("sodium"), directory, ledger::add));

        assertTrue(thrown.getMessage().contains("sodium"), "证据里必须点名是哪一件: " + thrown.getMessage());
        assertTrue(thrown.getMessage().contains("REFUSED"), "理由必须说清是哪个判决自相矛盾: " + thrown.getMessage());
        assertFalse(
                Files.exists(directory.resolve(REPORT)),
                "不变式必须在落盘之前拦下：一份自相矛盾的报表比没有报表更糟");
        assertTrue(ledger.isEmpty(), "不变式不许被降级成一行台账就算了: " + ledger);
    }

    @Test
    void refusedRowsAreNamedByModIdAndLandInTheFile(@TempDir Path directory) throws IOException {
        UmIr.Mod converted = mod("create", "create-1.20.1.jar");
        LoadRefusal metadataMissing = new LoadRefusal(
                Refusals.MOD_METADATA_MISSING,
                "create-1.20.1.jar",
                "CLS-006",
                "制品缺少可判定的加载器元数据，无法确定它属于哪种来源格式，因此整件拒绝加载",
                new Attribution.SingleModArtifact(
                        "create", "fabric.mod.json / META-INF/mods.toml", List.of("fabric.mod.json")),
                false);
        List<Path> jars = List.of(directory.resolve("create-1.20.1.jar"), directory.resolve("broken.jar"));
        List<String> ledger = new ArrayList<>();

        LoadReport report = LoadReportWriter.refused(List.of(metadataMissing), List.of(converted), jars);

        assertEquals(
                List.of("create", LoadReportWriter.undeclaredId("broken.jar")),
                report.artifacts().stream().map(LoadReport.Artifact::name).toList(),
                "有 id 的制品用 id 当名字，没有 id 的用「未声明 id（<jar 文件名>）」，不许留空、不许编一个");
        assertTrue(
                report.artifacts().stream().allMatch(item -> item.verdict() == LoadReport.Verdict.REFUSED),
                "没进运行期的制品只能是 REFUSED");
        assertEquals(
                LoadReport.Loader.FABRIC,
                report.artifacts().get(0).loader(),
                "来源格式取自转换结果，判不出来时才是 UNKNOWN");

        Optional<Path> written = LoadReportWriter.write(report, Set.of(), directory, ledger::add);

        assertTrue(written.isPresent(), "写盘失败只记账不抛，但这一路必须真的写出来: " + ledger);
        String json = Files.readString(directory.resolve(REPORT), StandardCharsets.UTF_8);
        assertTrue(json.contains("\"artifacts\""), "落盘内容必须是 artifacts[] 形状: " + json);
        LoadReport roundTrip = LoadReport.fromJson(json);
        assertEquals(
                List.of("create", LoadReportWriter.undeclaredId("broken.jar")),
                roundTrip.artifacts().stream().map(LoadReport.Artifact::name).toList(),
                "回读必须与写出的行一一对应");
        assertTrue(
                roundTrip.artifacts().get(0).details().stream()
                        .anyMatch(item -> Refusals.MOD_METADATA_MISSING.equals(item.code())),
                "拒绝码必须原样回到报表里，不许被折成别的桶: " + roundTrip.artifacts().get(0).details());
    }

    @Test
    void deliveredRowsAreNamedByModIdAndCarryTheInjectionLedger(@TempDir Path directory) throws IOException {
        UmIr.Mod sodium = modWithMixin("sodium", "sodium-1.20.1.jar", "com.example.SodiumMixin");
        InjectionEngine.LedgerEntry applied = new InjectionEngine.LedgerEntry(
                "com.example.SodiumMixin",
                "Inject",
                "METHOD",
                "net.minecraft.client.Minecraft",
                "tick()V",
                "HEAD",
                "",
                InjectionEngine.Status.APPLIED,
                "",
                "net.minecraft.client.Minecraft#tick@0",
                "已改写一条指令");
        List<String> ledger = new ArrayList<>();

        LoadReport report = LoadReportWriter.delivered(
                List.of(sodium),
                List.of(applied),
                List.of(new PendingEntrypoints.EntrypointOutcome("sodium", "INIT",
                        "com.example.SodiumMixin#onTick()V",
                        PendingEntrypoints.EntrypointOutcome.State.RAN, null)),
                List.of());

        LoadReport.Artifact artifact = report.artifacts().get(0);
        assertEquals("sodium", artifact.name(), "进运行期那一侧的名字也必须是模组 id，不是 jar 文件名");
        assertEquals(LoadReport.Loader.FABRIC, artifact.loader(), "来源格式按 sourceLoader 作答");
        assertEquals(
                LoadReport.Verdict.FULLY_EFFECTIVE,
                artifact.verdict(),
                "注入 APPLIED + 入口点执行过 → 完全生效; 明细=" + artifact.details());
        assertTrue(
                artifact.details().stream().anyMatch(item -> item.status() == LoadReport.StepStatus.APPLIED),
                "正例必须来自真实台账，不许凭「没观察到坏事」判生效: " + artifact.details());

        Optional<Path> written = LoadReportWriter.write(report, Set.of("sodium"), directory, ledger::add);

        assertTrue(written.isPresent(), "这一路必须写出来: " + ledger);
        LoadReport roundTrip = LoadReport.fromJson(Files.readString(directory.resolve(REPORT), StandardCharsets.UTF_8));
        assertEquals("sodium", roundTrip.artifacts().get(0).name(), "回读的名字同样是模组 id");
        assertEquals(
                LoadReport.Verdict.FULLY_EFFECTIVE,
                roundTrip.artifacts().get(0).verdict(),
                "回读的结论与写出的一致");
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

    private static UmIr.Mod modWithMixin(String modId, String fileName, String mixinClass) {
        UmIr.Origin origin = new UmIr.Origin("fabric", modId + ".mixins.json", "mixins[0]");
        UmIr.MixinConfig config = new UmIr.MixinConfig(
                modId + ".mixins.json",
                modId + ".mixins.json",
                "com.example",
                true,
                List.of(),
                List.of(new UmIr.MixinClass(
                        mixinClass, mixinClass.replace('.', '/') + ".class", UmIr.Side.BOTH, List.of(), origin)),
                origin);
        return new UmIr.Mod(
                UmIr.VERSION,
                "fabric",
                UmIr.Side.BOTH,
                new UmIr.Artifact(fileName, "0".repeat(63) + "1", 512L),
                new UmIr.Identity(modId, "1.0.0", modId),
                List.of(),
                List.of(config),
                List.of(),
                List.of());
    }
}
