package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.contract.ClauseRegistry;
import dev.unimute.failure.FailureKind;
import dev.unimute.schema.JsonSchemaLite;
import dev.unimute.testsupport.HostViews;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 运行层判据的端到端执行：阶段顺序、trace 确定性、比对器定位、失败三分法。
 * 全部跑在合成 fixture（真实 jar，零 Minecraft 依赖）上。
 */
class RuntimeKernelTest {

    private static final Path REPOSITORY_ROOT = ClauseRegistry.resolveRepositoryRoot();
    private static final String MINECRAFT_ENTRY = "net/minecraft/client/MinecraftClient.class";
    private static final String SLOT = "net.minecraft.client.MinecraftClient#tick()V";

    @Test
    void runsTheFixtureThroughEveryPhaseAndRecordsThePlan(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));

        RuntimeKernel.Outcome.Traced traced = assertInstanceOf(
                RuntimeKernel.Outcome.Traced.class, RuntimeKernel.run(List.of(mod), HostViews.fromJar(host), 2));

        assertEquals(
                List.of("DISCOVER", "CONVERT", "PREFLIGHT", "PLAN", "REGISTER", "INIT", "TICK", "TICK", "SHUTDOWN"),
                traced.trace().phases(),
                "生命周期必须按契约表逐阶段推进，TICK 逐次记录");
        assertEquals(List.of("examplemod"), traced.modIds());

        LoadTrace.RegistryEntry entry = traced.trace().registry().get(0);
        assertEquals(SLOT, entry.slot());
        assertEquals("examplemod", entry.modId());
        assertEquals("OVERWRITE", entry.strategy());

        assertTrue(traced.trace().events().contains(
                new LoadTrace.TraceEvent("INIT", "ENTRYPOINT",
                        "examplemod@INIT:com.example.mod.ExampleMod#onInitialize()V")),
                "INIT 必须按 modId → 插槽 → 类 → 方法分发入口点: " + traced.trace().events());
        assertEquals(2, traced.trace().ticks().size());
        assertEquals(List.of(0, 1), traced.trace().ticks().stream().map(LoadTrace.TickDigest::tick).toList());
        assertEquals(List.of(), JsonSchemaLite.validate(
                        REPOSITORY_ROOT.resolve("schema/runtime-trace-v1.schema.json"), traced.trace().toJson()),
                "trace 必须符合 schema/runtime-trace-v1.schema.json");
        assertEquals(List.of(), TraceValidator.problems(traced.trace()),
                "trace 必须通过语义校验器（序号/排序/摘要可重算）");
    }

    @Test
    void sameFixtureTwiceProducesByteIdenticalTrace(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));

        LoadTrace first = assertInstanceOf(
                        RuntimeKernel.Outcome.Traced.class, RuntimeKernel.run(List.of(mod), HostViews.fromJar(host), 3))
                .trace();
        LoadTrace second = assertInstanceOf(
                        RuntimeKernel.Outcome.Traced.class, RuntimeKernel.run(List.of(mod), HostViews.fromJar(host), 3))
                .trace();

        assertEquals(first.canonicalJson(), second.canonicalJson(), "同一输入两次运行必须逐字节相同");
        assertEquals(first.fingerprint(), second.fingerprint());
        assertTrue(TraceDiffer.identical(first, second));
        assertEquals(Optional.empty(), TraceDiffer.firstDivergence(first, second));
    }

    @Test
    void differNamesTheFirstDivergenceWithBothValues(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path overwrite = ModJarBuilder.minimalFabricMod(directory.resolve("mods-a"));
        Path inject = ModJarBuilder.fabricModWithInjectStrategy(directory.resolve("mods-b"));

        LoadTrace baseline = assertInstanceOf(
                        RuntimeKernel.Outcome.Traced.class, RuntimeKernel.run(List.of(overwrite), HostViews.fromJar(host), 1))
                .trace();
        LoadTrace changed = assertInstanceOf(
                        RuntimeKernel.Outcome.Traced.class, RuntimeKernel.run(List.of(inject), HostViews.fromJar(host), 1))
                .trace();

        // 两个制品的字节不同：第一处分歧必须落在 inputs（制品哈希），而不是被下游事件淹没
        TraceDiffer.Divergence inputs = TraceDiffer.firstDivergence(baseline, changed).orElseThrow();
        assertEquals("inputs", inputs.section(), "制品字节不同时第一处分歧必须是 inputs: " + inputs.describe());
        assertTrue(inputs.expected().contains(baseline.inputs().get(0).sha256()), inputs.expected());
        assertTrue(inputs.actual().contains(changed.inputs().get(0).sha256()), inputs.actual());

        // 只改一处注册（结构与输入都相同）时，第一处分歧必须落在 registry 并给出双方值
        LoadTrace sameInputsDifferentRegistry = new LoadTrace(
                baseline.traceVersion(),
                baseline.inputs(),
                baseline.phases(),
                baseline.events(),
                baseline.refusals(),
                List.of(new LoadTrace.RegistryEntry(
                        baseline.registry().get(0).slot(),
                        baseline.registry().get(0).modId(),
                        baseline.registry().get(0).member(),
                        "INJECT")),
                baseline.ticks());

        TraceDiffer.Divergence registry =
                TraceDiffer.firstDivergence(baseline, sameInputsDifferentRegistry).orElseThrow();
        assertEquals("registry", registry.section());
        assertEquals(0, registry.index());
        assertTrue(registry.expected().endsWith("|OVERWRITE"), registry.expected());
        assertTrue(registry.actual().endsWith("|INJECT"), registry.actual());
        assertTrue(registry.describe().contains("第一处分歧"), registry.describe());
    }

    @Test
    void traceCarriesNoTimestampOrAbsolutePath(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));

        String trace = assertInstanceOf(
                        RuntimeKernel.Outcome.Traced.class, RuntimeKernel.run(List.of(mod), HostViews.fromJar(host), 1))
                .trace()
                .canonicalJson();

        assertTrue(!trace.matches("(?s).*[A-Za-z]:[/\\\\].*"), "trace 不得出现盘符路径: " + trace);
        assertTrue(!trace.contains(directory.toString()), "trace 不得出现绝对路径");
        assertTrue(!trace.contains("/tmp"), "trace 不得出现 POSIX 绝对路径");
        assertTrue(!trace.matches("(?s).*\\b\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}.*"), "trace 不得出现时间戳");
        assertTrue(trace.contains("examplemod-1.0.0.jar"), "制品只以文件名出现在 trace 里");
    }

    @Test
    void illegalTransitionsAreRefusedWithPhaseNames() {
        PhaseMachine machine = new PhaseMachine();

        Phase.IllegalTransition notFromFirst = assertThrows(Phase.IllegalTransition.class, () -> machine.enter(Phase.CONVERT));
        assertEquals("尚未开始", notFromFirst.from());
        assertEquals(Phase.CONVERT, notFromFirst.to());
        assertTrue(notFromFirst.getMessage().contains("DISCOVER"), notFromFirst.getMessage());

        machine.enter(Phase.DISCOVER);
        Phase.IllegalTransition skipped = assertThrows(Phase.IllegalTransition.class, () -> machine.enter(Phase.PLAN));
        assertTrue(skipped.reason().contains("CONVERT"), skipped.reason());
        assertTrue(skipped.reason().contains("PREFLIGHT"), skipped.reason());

        machine.enter(Phase.CONVERT);
        Phase.IllegalTransition backwards = assertThrows(Phase.IllegalTransition.class, () -> machine.enter(Phase.DISCOVER));
        assertTrue(backwards.reason().contains("回退"), backwards.reason());

        machine.enter(Phase.PREFLIGHT);
        machine.enter(Phase.PLAN);
        machine.enter(Phase.REGISTER);
        machine.enter(Phase.INIT);
        machine.enter(Phase.TICK);
        machine.enter(Phase.TICK);
        assertEquals(List.of("DISCOVER", "CONVERT", "PREFLIGHT", "PLAN", "REGISTER", "INIT", "TICK", "TICK"),
                machine.entered().stream().map(Phase::name).toList(), "TICK 可以重复");

        machine.enter(Phase.SHUTDOWN);
        Phase.IllegalTransition afterShutdown =
                assertThrows(Phase.IllegalTransition.class, () -> machine.enter(Phase.TICK));
        assertTrue(afterShutdown.reason().contains("SHUTDOWN"), afterShutdown.reason());
    }

    @Test
    void illegalTransitionIsAttributedToTheLoaderDefect() {
        PhaseMachine machine = new PhaseMachine();
        machine.enter(Phase.DISCOVER);

        Phase.IllegalTransition violation = assertThrows(Phase.IllegalTransition.class, () -> machine.enter(Phase.INIT));

        assertEquals(Phase.IllegalTransition.CODE, violation.asRefusal().code());
        assertEquals(FailureKind.LOADER_DEFECT, violation.asRefusal().attribution().kind(),
                "阶段顺序是加载器自己的不变量：归 LOADER_DEFECT，不引入第四种运行期错误标签");
        assertEquals("CLS-018", violation.asRefusal().clause());
    }

    /** 宿主 jar：只有 MinecraftClient 这个测试桩类，不含任何游戏代码。 */
    private static Path hostJar(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(MINECRAFT_ENTRY, ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient"));
        return ModJarBuilder.write(directory, "host.jar", entries);
    }
}
