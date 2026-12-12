package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.testsupport.ModJarBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 生产入口 {@link LoaderMain} 的可运行契约：退出码三档、stdout 的内容、stderr 的用法。
 *
 * <p>测试直接调 {@link LoaderMain#run(String[], PrintStream, PrintStream)}，不用 {@link System#exit}——
 * 入口的退出码就是它的返回值，所以进程级行为可以在同一个测试 JVM 里逐条断言。
 *
 * <p>用例覆盖三档退出码（0 通过 / 1 拒绝 / 2 参数错误），以及「IO 错误不折算成退出码」这条边界。
 */
class LoaderMainTest {

    private static final String HOST_ENTRY = "net/minecraft/client/MinecraftClient.class";

    /** 退出码 0：stdout 必须写出 mod id 与插槽，stderr 必须为空。 */
    @Test
    void printsTheModIdsAndSlotsAndExitsZeroWhenTheLoadIsPlanned(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));

        Captured captured = capture(host.toString(), mod.toString());

        assertEquals(LoaderMain.EXIT_PLANNED, captured.exitCode(), captured.err());
        assertEquals("", captured.err(), "通过时不得往 stderr 写东西");
        assertTrue(captured.out().contains("PASS"), captured.out());
        assertTrue(captured.out().contains("modIds: examplemod"), "stdout 必须写出 mod id: " + captured.out());
        assertTrue(
                captured.out().contains("slot net.minecraft.client.MinecraftClient#tick()V mod=examplemod"),
                "stdout 必须写出插槽及其占用者: " + captured.out());
        assertTrue(captured.out().contains("skipped.plan=0"),
                "PASS 后必须报告计划级跳过的可选项数量（键名带作用域，别再印裸 skipped=）: " + captured.out());
    }

    /** 退出码 1：宿主编不出注入目标，stdout 逐条给出具体码并给出四桶计数。 */
    /**
     * 宿主一个类都没有（`coverage=INCOMPLETE`）时**不拒**：我们判不了目标在不在，那是「我方未证」。
     *
     * <p><b>本用例只覆盖 {@code coverage=INCOMPLETE} 的宽容方向；{@code COMPLETE} 方向的拒绝路径当前没有夹具</b>
     * （缺口登记在 UNIM-82）：要它成立，宿主索引必须带 {@code provenance=present} 指纹，而那个指纹只能由 L3
     * 从真实客户端 jar 产出。用夹具伪造一份 provenance 等于自己写一个假的完整视野去证明判据，比没有更糟。
     *
     * <p>判据线（主导者裁定）：{@code coverage} 完整且宿主确实没有该类 ⇒ 模组缺陷、必须拒；
     * {@code coverage} 不完整 ⇒ 我方未证、缺口 + 继续加载。
     */
    @Test
    void unjudgeableTargetDoesNotRefuseAndRecordsTheDebt(@TempDir Path directory)
            throws IOException {
        Path host = emptyHostJar(directory.resolve("host"));
        Path mod = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));

        Captured captured = capture(host.toString(), mod.toString());

        assertEquals(LoaderMain.EXIT_PLANNED, captured.exitCode(), captured.err());
        assertTrue(captured.out().contains("PASS"), "视野不完整时不许把模组拒掉: " + captured.out());
        assertTrue(captured.out().contains("MIXIN_TARGET_NAME_NOT_PROJECTED"),
                "判不了目标在不在时必须落我方债并点名它，不许静默: " + captured.out());
        assertTrue(captured.out().contains("DEBT"), "债要在启动摘要里逐条列出来: " + captured.out());
        assertTrue(captured.out().contains("clause="), "债行必须带条款: " + captured.out());
        assertTrue(captured.out().contains("subject=examplemod"), "债行必须带 subject: " + captured.out());
    }

    /** required=false 的目标缺失：PASS 且 skipped=N，不产生拒绝记录。 */
    @Test
    void unjudgeableOptionalMixinIsRecordedAsDebtInsteadOfSkipped(@TempDir Path directory)
            throws IOException {
        Path host = emptyHostJar(directory.resolve("host"));
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", """
                {
                  "schemaVersion": 1,
                  "id": "examplemod",
                  "version": "1.0.0",
                  "entrypoints": {"main": ["com.example.mod.ExampleMod"]},
                  "mixins": ["examplemod.mixins.json"]
                }
                """.getBytes(StandardCharsets.UTF_8));
        entries.put("examplemod.mixins.json", """
                {
                  "package": "com.example.mixin",
                  "required": false,
                  "mixins": ["ExampleMixin"]
                }
                """.getBytes(StandardCharsets.UTF_8));
        entries.put("com/example/mod/ExampleMod.class", ModJarBuilder.classBytes("com.example.mod.ExampleMod"));
        entries.put("com/example/mixin/ExampleMixin.class", ModJarBuilder.classBytes("com.example.mixin.ExampleMixin"));
        Path mod = ModJarBuilder.write(directory.resolve("mods"), "examplemod-1.0.0.jar", entries);

        Captured captured = capture(host.toString(), mod.toString());

        assertEquals(LoaderMain.EXIT_PLANNED, captured.exitCode(), captured.out());
        // 这次夹具的宿主**一个类都没有**（class_entries=0 ⇒ coverage=INCOMPLETE），所以判不了目标在不在：
        // 落我方债、继续加载。`required=false` 的跳过分支要求先确认「目标类不存在」，那要有能解析出目标类的
        // 宿主索引（见 T1TailsProductionTest 那一族的夹具）——这里断的是宽容方向，不是跳过方向。
        assertTrue(captured.out().contains("MIXIN_TARGET_NAME_NOT_PROJECTED"),
                "判不了目标在不在时必须落我方债并点名它，不许静默: " + captured.out());
        assertTrue(captured.out().contains("DEBT"), "债要在启动摘要里逐条列出来: " + captured.out());
    }

    /** 退出码 2：一个参数都没有。 */
    @Test
    void printsTheUsageAndExitsTwoWhenNoArgumentIsGiven(@TempDir Path directory) throws IOException {
        Captured captured = capture();

        assertEquals(LoaderMain.EXIT_USAGE, captured.exitCode());
        assertEquals("", captured.out(), "参数错误不产生判决输出");
        assertTrue(captured.err().contains("用法"), "参数错误必须打印用法: " + captured.err());
        assertTrue(captured.err().contains(LoaderMain.class.getName()), captured.err());
    }

    /**
     * 零模组是合法调用，不是参数错误。
     *
     * <p>原来的断言是 {@code exit 2} + 「没有待加载的模组 jar」。那等于我们的加载器在一个模组都没装时
     * 拒绝启动——而「全新安装」恰恰是最常见的真实状态，所以这条断言本身就错了，不是产品错了。
     *
     * <p>现在的判据：判决行 {@code PASS}、明说本次零模组、模组清单为空。
     *
     * <p>内置注入源（{@code source=BUILTIN}）那一行只在 {@code --run} 那条路上打印（
     * {@code InjectionWiring.apply} 只由 {@code runHost} 调），规划态看不到它——所以这里不断言它：
     * 在规划态断言一条产品根本不打的日志，只会得到一条假绿。
     */
    @Test
    void zeroModsIsALegalLaunchThatStillPasses(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));

        Captured captured = capture(host.toString());

        assertEquals(LoaderMain.EXIT_PLANNED, captured.exitCode(), captured.err());
        assertTrue(captured.out().contains("PASS"), captured.out());
        assertTrue(captured.out().contains("mods 0 本次没有任何模组"), captured.out());
        assertTrue(captured.out().contains("modIds: "), "零模组也要给出（空的）模组清单: " + captured.out());
    }

    /** 退出码 2：路径不存在——宿主与模组两侧都要判出来，且不得当成拒绝（1）。 */
    @Test
    void printsTheUsageAndExitsTwoWhenAJarPathDoesNotExist(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path missing = directory.resolve("mods/absent.jar");

        Captured missingMod = capture(host.toString(), missing.toString());
        assertEquals(LoaderMain.EXIT_USAGE, missingMod.exitCode(), "模组 jar 不存在是参数错误，不是拒绝");
        assertTrue(missingMod.err().contains("模组 jar 不存在"), missingMod.err());

        Captured missingHost = capture(missing.toString(), missing.toString());
        assertEquals(LoaderMain.EXIT_USAGE, missingHost.exitCode());
        assertTrue(missingHost.err().contains("宿主 jar 不存在"), missingHost.err());
    }

    /**
     * 边界：不是 zip 的制品<b>不是</b> IO 错误，而是零个条目的制品，于是走拒绝路径（码
     * {@code MOD_METADATA_MISSING}、退出码 1）。这里锁住「读不动的内容不会被当成通过」。
     *
     * <p>{@link IOException} 只留给真正的文件系统故障（路径不可读）；那种情况入口让它照常抛出，
     * 不折算成三档判决之一——见 {@link LoaderMain} 的类注释。
     */
    @Test
    void nonZipArtifactIsRefusedWithACodeInsteadOfBeingPassed(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path broken = directory.resolve("mods/broken.jar");
        Files.createDirectories(broken.getParent());
        Files.writeString(broken, "这不是 zip");

        Captured captured = capture(host.toString(), broken.toString());

        assertEquals(LoaderMain.EXIT_REFUSED, captured.exitCode());
        // 旧断言编码的是「非 zip = 零条目 = 缺元数据」；现在的证据形态是制品根本读不出条目，
        // 因此结论从「缺元数据」改为「制品不可读」，归因仍是模组制品侧。
        // 断言的对象不变：拒绝行里必须出现**那个码**（L2 把 ARTIFACT_UNREADABLE 收成
        // Refusals.MOD_ARCHIVE_UNREADABLE 的别名后，值跟着变）。不许改成「只要拒绝就行」——那样这条用例
        // 就再也不验码了。
        assertTrue(captured.out().contains(dev.unimute.failure.Refusals.MOD_ARCHIVE_UNREADABLE), captured.out());
        assertTrue(captured.out().contains("total=1"), captured.out());
    }

    private static Captured capture(String... args) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try (PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
                PrintStream errStream = new PrintStream(err, true, StandardCharsets.UTF_8)) {
            int exitCode = LoaderMain.run(args, outStream, errStream);
            return new Captured(exitCode, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
        }
    }

    private record Captured(int exitCode, String out, String err) {}

    private static Path hostJar(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(HOST_ENTRY, ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient"));
        return ModJarBuilder.write(directory, "host.jar", entries);
    }

    /** 空宿主 jar：类结构里什么都没有，注入目标一律解析不到。 */
    private static Path emptyHostJar(Path directory) throws IOException {
        return ModJarBuilder.write(directory, "host-empty.jar", Map.of());
    }
}
