package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.testsupport.ModJarBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 玩家 {@code --strict} 的**最后一跳**必须被证到：命令行的 {@code --strict} → {@code runHost} →
 * {@code InjectionWiring} → 注入引擎自证行里的那个布尔。
 *
 * <p><b>为什么这一格单独立用例。</b>今天同一形态踩过两次：「{@code defaultRequire >= 1} 当成不许有缺口」
 * 与「产品装配点调两参 {@code applyPerSource}」——两次都是**值在某一跳丢了**，而日志里只剩结局，
 * 看不出是哪一跳。这一条从命令行进，一直走到装配自证行，断的是「玩家开的那个开关真的到了引擎」。
 *
 * <p>完全合成夹具：一个只有一个类的宿主 jar、零模组、零库、零映射。库 jar 与真实客户端 jar 一律不碰——
 * 依赖 {@code D:/Minecraft/**} 的挂在 CI 上是 assumption-skip，那不算覆盖。
 */
class StrictFlagReachesTheEngineTest {

    private static final String HOST_ENTRY = "net/minecraft/client/MinecraftClient.class";

    @Test
    void theCommandLineFlagReachesTheInjectionAssembly(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory);

        Captured captured = capture("--run", "--strict", host.toString());

        assertTrue(captured.out().contains("loader-strict strict=true source=command-line"),
                "最后一跳必须自己出声：这个值从命令行进、往下传的是 true。实际输出: " + captured.out());
        assertTrue(captured.out().contains("injection source-tables"),
                "没走到注入装配，这条用例什么也没证明: " + captured.out());
        assertTrue(captured.out().contains("strict=true"),
                "装配自证行里的 strict 必须是 true（那就是引擎收到的值）: " + captured.out());
        assertTrue(!captured.out().contains("strict=false"),
                "同一次启动里不许同时出现两个 strict 值: " + captured.out());
    }

    @Test
    void withoutTheFlagTheAssemblySaysFalseAndNamesTheDefaultAsItsSource(@TempDir Path directory)
            throws IOException {
        Path host = hostJar(directory);

        Captured captured = capture("--run", host.toString());

        assertTrue(captured.out().contains("loader-strict strict=false source=default"),
                "没开严格模式也要写一行，并把来源说成 default: " + captured.out());
        assertTrue(captured.out().contains("injection source-tables") && captured.out().contains("strict=false"),
                "装配自证行里的 strict 必须是 false: " + captured.out());
        assertTrue(!captured.out().contains("strict=true"),
                "没开严格模式的启动里不许出现 strict=true: " + captured.out());
    }

    private static Path hostJar(Path directory) throws IOException {
        return ModJarBuilder.write(directory.resolve("host"), "host.jar",
                Map.of(HOST_ENTRY, ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient")));
    }

    private static Captured capture(String... args) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try (PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
                PrintStream errStream = new PrintStream(err, true, StandardCharsets.UTF_8)) {
            int exitCode = LoaderMain.run(args, outStream, errStream);
            return new Captured(exitCode, out.toString(StandardCharsets.UTF_8),
                    err.toString(StandardCharsets.UTF_8));
        }
    }

    private record Captured(int exitCode, String out, String err) {}
}
