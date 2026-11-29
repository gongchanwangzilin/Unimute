package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.testsupport.HostViews;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 单份 trace 的语义校验：审查员用 JsonSchemaLite 对十几种篡改全部放行，因为约束只写在 description 里。
 * 这里逐条证明 {@link TraceValidator} 会拒绝它们——校验器是判据的一部分，不是装饰。
 */
class TraceValidatorTest {

    @Test
    void cleanTraceHasNoProblems(@TempDir Path directory) throws IOException {
        assertEquals(List.of(), TraceValidator.problems(cleanTrace(directory)));
    }

    @Test
    void reversedRegistryIsRejected(@TempDir Path directory) throws IOException {
        LoadTrace clean = cleanTrace(directory);
        LoadTrace extra = twoModTrace(directory);
        List<LoadTrace.RegistryEntry> reversed = new ArrayList<>(extra.registry());
        java.util.Collections.reverse(reversed);

        List<String> problems = TraceValidator.problems(copy(extra, extra.inputs(), extra.phases(), extra.events(),
                extra.refusals(), reversed, extra.ticks()));

        assertTrue(problems.stream().anyMatch(problem -> problem.contains("registry 必须按")),
                "registry 顺序反转必须被拒: " + problems);
        assertEquals(List.of(), TraceValidator.problems(clean));
    }

    @Test
    void skippedTickNumberIsRejected(@TempDir Path directory) throws IOException {
        LoadTrace clean = cleanTrace(directory);
        List<LoadTrace.TickDigest> ticks = new ArrayList<>(clean.ticks());
        ticks.set(1, new LoadTrace.TickDigest(5, ticks.get(1).digest()));

        List<String> problems = TraceValidator.problems(
                copy(clean, clean.inputs(), clean.phases(), clean.events(), clean.refusals(), clean.registry(), ticks));

        assertTrue(problems.stream().anyMatch(problem -> problem.contains("连号")),
                "ticks 跳号必须被拒: " + problems);
    }

    @Test
    void duplicateTickNumberIsRejected(@TempDir Path directory) throws IOException {
        LoadTrace clean = cleanTrace(directory);
        List<LoadTrace.TickDigest> ticks = new ArrayList<>(clean.ticks());
        ticks.set(1, new LoadTrace.TickDigest(0, ticks.get(1).digest()));

        List<String> problems = TraceValidator.problems(
                copy(clean, clean.inputs(), clean.phases(), clean.events(), clean.refusals(), clean.registry(), ticks));

        assertTrue(problems.stream().anyMatch(problem -> problem.contains("连号")),
                "ticks 重复必须被拒: " + problems);
    }

    @Test
    void truncatedPhaseSequenceIsRejected(@TempDir Path directory) throws IOException {
        LoadTrace clean = cleanTrace(directory);

        List<String> problems = TraceValidator.problems(
                copy(clean, clean.inputs(), List.of("DISCOVER", "SHUTDOWN"), clean.events(), clean.refusals(),
                        clean.registry(), clean.ticks()));

        assertTrue(problems.stream().anyMatch(problem -> problem.contains("阶段转移")),
                "phases=[DISCOVER,SHUTDOWN] 必须被拒: " + problems);
    }

    @Test
    void swappedEventsAreRejected(@TempDir Path directory) throws IOException {
        LoadTrace clean = cleanTrace(directory);
        List<LoadTrace.TraceEvent> events = new ArrayList<>(clean.events());
        LoadTrace.TraceEvent first = events.get(0);
        events.set(0, events.get(1));
        events.set(1, first);

        List<String> problems = TraceValidator.problems(
                copy(clean, clean.inputs(), clean.phases(), events, clean.refusals(), clean.registry(), clean.ticks()));

        assertTrue(problems.stream().anyMatch(problem -> problem.contains("按阶段顺序推进")),
                "事件顺序交换必须被拒: " + problems);
    }

    @Test
    void tamperedDispatchSubjectBreaksTheTickDigest(@TempDir Path directory) throws IOException {
        LoadTrace clean = cleanTrace(directory);
        List<LoadTrace.TraceEvent> events = new ArrayList<>(clean.events());
        for (int index = 0; index < events.size(); index++) {
            LoadTrace.TraceEvent event = events.get(index);
            if ("DISPATCH".equals(event.kind())) {
                events.set(index, new LoadTrace.TraceEvent(event.phase(), event.kind(), "被篡改的分发对象"));
                break;
            }
        }

        List<String> problems = TraceValidator.problems(
                copy(clean, clean.inputs(), clean.phases(), events, clean.refusals(), clean.registry(), clean.ticks()));

        assertTrue(problems.stream().anyMatch(problem -> problem.contains("digest")),
                "改 subject 必须让 tick 摘要对不上: " + problems);
    }

    @Test
    void clearedTicksAreRejected(@TempDir Path directory) throws IOException {
        LoadTrace clean = cleanTrace(directory);

        List<String> problems = TraceValidator.problems(
                copy(clean, clean.inputs(), clean.phases(), clean.events(), clean.refusals(), clean.registry(),
                        List.of()));

        assertTrue(problems.stream().anyMatch(problem -> problem.contains("DISPATCH")),
                "清空 ticks 必须被拒（DISPATCH 事件数与 tick 数对不上）: " + problems);
    }

    @Test
    void refusalTraceMustStopWhereTheDecisionWasMade(@TempDir Path directory) throws IOException {
        LoadTrace clean = cleanTrace(directory);
        List<LoadTrace.RefusalEntry> refusals =
                List.of(new LoadTrace.RefusalEntry("MOD_METADATA_MISSING", "MOD_DEFECT", "CLS-006", "x.jar", "样本"));
        List<LoadTrace.TraceEvent> events = new ArrayList<>(clean.events());
        events.add(new LoadTrace.TraceEvent("CONVERT", "REFUSED", "MOD_METADATA_MISSING"));

        List<String> problems = TraceValidator.problems(
                copy(clean, clean.inputs(), clean.phases(), events, refusals, clean.registry(), clean.ticks()));

        assertTrue(problems.stream().anyMatch(problem -> problem.contains("必须停在 CONVERT 或 PREFLIGHT")),
                "拒绝的 trace 不能走完 SHUTDOWN: " + problems);
    }

    private static LoadTrace copy(
            LoadTrace source,
            List<LoadTrace.TraceInputs> inputs,
            List<String> phases,
            List<LoadTrace.TraceEvent> events,
            List<LoadTrace.RefusalEntry> refusals,
            List<LoadTrace.RegistryEntry> registry,
            List<LoadTrace.TickDigest> ticks) {
        return new LoadTrace(source.traceVersion(), inputs, phases, events, refusals, registry, ticks);
    }

    private static LoadTrace cleanTrace(Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));
        return assertInstanceOf(
                        RuntimeKernel.Outcome.Traced.class, RuntimeKernel.run(List.of(mod), HostViews.fromJar(host), 2))
                .trace();
    }

    /**
     * 手工构造的两条目 trace：只求结构自洽（阶段走完 SHUTDOWN、无事件、无 tick），
     * 这样才能单独检验「注册表顺序」这一条，而不被运行层的冲突判定挡住。
     */
    private static LoadTrace twoModTrace(Path directory) {
        List<LoadTrace.RegistryEntry> registry = List.of(
                new LoadTrace.RegistryEntry("net.minecraft.client.MinecraftClient#tick()V", "aaa", "tick()V", "INJECT"),
                new LoadTrace.RegistryEntry("net.minecraft.client.MinecraftClient#tick()V", "zzz", "tick()V", "INJECT"));
        List<String> phases = List.of("DISCOVER", "CONVERT", "PREFLIGHT", "PLAN", "REGISTER", "INIT", "SHUTDOWN");
        return new LoadTrace(LoadTrace.TRACE_VERSION, List.of(), phases, List.of(), List.of(), registry, List.of());
    }

    private static Path hostJar(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("net/minecraft/client/MinecraftClient.class",
                ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient"));
        return ModJarBuilder.write(directory, "host.jar", entries);
    }
}
