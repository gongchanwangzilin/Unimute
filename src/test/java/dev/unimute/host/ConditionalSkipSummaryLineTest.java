package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * 「本次因 plugin 门控跳过了几条」这条汇总行必须在启动摘要里出现。
 *
 * <p>为什么要单独立一条：这条行由 {@code MixinPreflight…conditionalSkipLine()} 算出来，但在一段时间里
 * **只有用例在调它，产品里没有任何打印点**——那正是本仓反复判过的「算得出、没人看得见」。
 * 逐条留痕（{@code skippedOptional mixin=…}）不能代替汇总：一条日志里有十五条逐条行时，
 * 读的人要的是「一共几条」。
 *
 * <p>判据取**缺省形态**：{@code mixin.skipped.plugin=0 names=[]}。这一条比「有跳过时印出来」更硬——
 * 没有跳过时也印，才能把「没有跳过」与「没打印」分成两个形态；只测非零那条，等于只测了判据的一半。
 *
 * <p>为什么另起文件而不加进 {@code LoaderMainTest}：那份是冻结文件（{@code contracts/frozen-files.json}
 * 登记），层线程不许改；新增文件只触发重算链记账，不动既有断言。
 */
class ConditionalSkipSummaryLineTest {

    private static final String HOST_ENTRY = "net/minecraft/client/MinecraftClient.class";

    @Test
    void startupSummaryAlwaysPrintsTheConditionalSkipSummaryLine(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));
        Captured captured = capture(host.toString(), mod.toString());

        assertEquals(LoaderMain.EXIT_PLANNED, captured.exitCode(), captured.err());
        assertTrue(
                captured.out().contains("mixin.skipped.plugin=0 names=[]"),
                "本次没有 plugin 门控跳过时也必须印出这一行（并且带上 reason），否则「没有跳过」与「没打印」"
                        + "在日志里是同一个形态: " + captured.out());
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
