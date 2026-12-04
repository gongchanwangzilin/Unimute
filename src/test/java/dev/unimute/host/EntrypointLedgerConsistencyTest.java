package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.convert.FabricConverter;
import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.ModJarBuilder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 同一份日志里两处不许相反：派发成功之后，「本次加载我们放弃了什么」里不许再写
 * 「没派发 [ENTRYPOINT_NOT_REACHED]」。
 *
 * <p><b>为什么这条非有不可。</b>第九轮真机形态：
 *
 * <pre>
 * entrypoints ran=1 … entrypoints outcome mod=s5probe slot=INIT state=RAN
 * 但摘要写：abandoned … 没派发 [ENTRYPOINT_NOT_REACHED]
 * </pre>
 *
 * 两处相反时读者无法判断谁对——而这条台账的用处正是回答「这次到底漏了什么」。
 * 成因是报告在**入口点跑之前**取了一份结局快照，之后同一份报告又被求值一次（{@code phase=exited}），
 * 用的还是旧快照。判据因此是「两次求值之间结局变了，第二次必须看见」。
 */
class EntrypointLedgerConsistencyTest {

    private static final String MOD_ID = "ledgerprobe";
    private static final String ENTRY_CLASS = "com.example.mod.ExampleMod";
    private static final String PROBE_METADATA = """
            {
              "schemaVersion": 1,
              "id": "ledgerprobe",
              "version": "0.1.0",
              "name": "ledger consistency probe",
              "environment": "*",
              "entrypoints": {
                "main": ["com.example.mod.ExampleMod"]
              }
            }
            """;

    @Test
    void afterASuccessfulDispatchTheSummaryStopsNamingTheEntrypointAsNotReached(@TempDir Path directory)
            throws Exception {
        Path jar = probeJar(directory);
        UmIr.Mod ir = assertInstanceOf(
                        FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar))
                .ir();
        List<PendingEntrypoints.EntrypointOutcome> outcomes = new ArrayList<>();

        HostLauncher.ReportSource source = new HostLauncher.ReportSource(List.of(jar));
        source.facts(List.of(ir), List.of(), () -> List.copyOf(outcomes), List.of());

        // 第一次求值：入口点还没派发——这时「没跑到」是真话，必须出现。
        List<String> beforeDispatch = source.get().abandonedLines();
        assertTrue(beforeDispatch.stream().anyMatch(line -> line.contains("ENTRYPOINT_NOT_REACHED")),
                "没派发时必须写「没跑到」，否则这条会不会出现就没人验过: " + beforeDispatch);

        // 派发成功：台账记一条 RAN，报表**同一份来源**再求值一次。
        UmIr.Entrypoint entrypoint = ir.entrypoints().get(0);
        outcomes.add(new PendingEntrypoints.EntrypointOutcome(
                MOD_ID,
                entrypoint.slot().name(),
                entrypoint.className() + "#" + entrypoint.methodName() + entrypoint.descriptor(),
                PendingEntrypoints.EntrypointOutcome.State.RAN,
                null));
        List<String> afterDispatch = source.get().abandonedLines();

        assertFalse(afterDispatch.stream().anyMatch(line -> line.contains("ENTRYPOINT_NOT_REACHED")),
                "派发成功之后摘要里再写「没派发」就是两处相反——台账的用处正是回答「这次到底漏了什么」: "
                        + afterDispatch);
    }

    private static Path probeJar(Path directory) throws Exception {
        Map<String, byte[]> entries = new java.util.LinkedHashMap<>();
        entries.put("fabric.mod.json", PROBE_METADATA.getBytes(StandardCharsets.UTF_8));
        entries.put(ENTRY_CLASS.replace('.', '/') + ".class", ModJarBuilder.classBytes(ENTRY_CLASS));
        return ModJarBuilder.write(directory, MOD_ID + "-0.1.0.jar", entries);
    }
}
