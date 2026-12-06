package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.testsupport.ModJarBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 启动摘要里两条「算得出、必须印出来」的行。它们放在一个文件里，是因为判据同形：
 * **缺省形态也要印**——否则「本次没有」与「没人打印」在日志里是同一个形态。
 *
 * <ol>
 *   <li>{@code mixin.skipped.plugin=0 names=[]}（plugin 门控跳过的汇总，逐条留痕不能代替汇总）；</li>
 *   <li>{@code shim.demand.pending classes=<D> reason=index.has-no-shim-source}（垫片面需求的实数）。</li>
 * </ol>
 *
 * <p>第二条尤其要钉住「**不许印 {@code cov}**」：带 SHIM 源的索引还没搬进启动路径，那时算出来的
 * {@code cov} 恒为 0，而 0 会被读成「垫片面一条都没覆盖」——那是把「我们没问」写成「没有」。
 *
 * <p>为什么另起文件而不加进 {@code LoaderMainTest}：那份是冻结文件（{@code contracts/frozen-files.json}
 * 登记），层线程不许改；新增文件只触发重算链记账，不动既有断言。
 */
class StartupSummaryLinesTest {

    private static final String HOST_ENTRY = "net/minecraft/client/MinecraftClient.class";

    @Test
    void startupSummaryAlwaysPrintsTheConditionalSkipSummaryLine(@TempDir Path directory) throws IOException {
        Captured captured = runOnce(directory);

        assertEquals(LoaderMain.EXIT_PLANNED, captured.exitCode(), captured.err());
        assertTrue(
                captured.out().contains("mixin.skipped.plugin=0 names=[]"),
                "本次没有 plugin 门控跳过时也必须印出这一行（并带 reason），否则「没有跳过」与「没打印」"
                        + "在日志里是同一个形态: " + captured.out());
    }

    @Test
    void startupSummaryPrintsShimDemandAsPendingInsteadOfAZeroCoverage(@TempDir Path directory) throws IOException {
        Captured captured = runOnce(directory);

        assertEquals(LoaderMain.EXIT_PLANNED, captured.exitCode(), captured.err());
        assertTrue(
                captured.out().contains("shim.demand.pending classes="),
                "垫片面需求必须有一行自述（哪怕是 0 个被点名，那也是一个真值）: " + captured.out());
        assertTrue(
                captured.out().contains("reason=index.has-no-shim-source"),
                "没有带 SHIM 源的索引时必须写清原因，读的人才分得出「缺席」与「零覆盖」: " + captured.out());
        assertFalse(
                captured.out().contains("cov="),
                "**不许印覆盖率**：没有 SHIM 源时它恒为 0，印出来就是把「我们没问」写成一个数: " + captured.out());
    }

    private static Captured runOnce(Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));
        return capture(host.toString(), mod.toString());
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

    private static Path hostJar(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(HOST_ENTRY, ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient"));
        return ModJarBuilder.write(directory, "host.jar", entries);
    }

    private record Captured(int exitCode, String out, String err) {}
}
