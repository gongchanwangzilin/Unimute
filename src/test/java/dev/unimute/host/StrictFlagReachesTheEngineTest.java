package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LedgerCodes;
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
 * 玩家 {@code --strict} 的**最后一跳**必须被证到：命令行的 {@code --strict} → {@code runHost} →
 * {@code InjectionWiring} → 注入引擎自证行里的那个布尔，以及它带来的**结局差**。
 *
 * <p><b>为什么这一格单独立用例。</b>今天同一形态踩过两次：「{@code defaultRequire >= 1} 当成不许有缺口」
 * 与「产品装配点调两参 {@code applyPerSource}」——两次都是**值在某一跳丢了**，而日志里只剩结局，
 * 看不出是哪一跳。这一条从命令行进，一直走到注入台账。
 *
 * <p>完全合成夹具：宿主 jar 只有一个类，制品是现场写的一个混合类（普通 {@code @At("RETURN")} + 带
 * {@code @At.desc} 的能力缺口），零库、零映射。库 jar 与真实客户端 jar 一律不碰——依赖
 * {@code D:/Minecraft/**} 的夹具在 CI 上是 assumption-skip，那不算覆盖。
 */
class StrictFlagReachesTheEngineTest {

    private static final String HOST_ENTRY = "net/minecraft/client/MinecraftClient.class";

    /** 缺口码：上游 0.8.5 的 {@code @At.desc} 我们没实现这一维，形态合法而没承载。 */
    private static final String GAP = LedgerCodes.AT_ELEMENT_UNSUPPORTED;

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
    }

    /**
     * 同一个输入、只改玩家开关：缺口从 {@code absent}（SKIPPED）变成 {@code REFUSED}，**码不变**。
     *
     * <p>断的是结局差而不是字符串：宽松档里这条缺口是「模组少一处功能、玩家知情」，严格档里是
     * 「带同一个码拒绝」。两档说的是同一批事实，只有结局不同——所以两个码必须一模一样。
     */
    @Test
    void theOnlyThingThatChangesBetweenLenientAndStrictIsTheVerdictOfTheSameGap(@TempDir Path directory)
            throws IOException {
        Path host = hostJar(directory);
        Path mod = probeMod(directory);

        Captured lenient = capture("--run", host.toString(), mod.toString());
        Captured strict = capture("--run", "--strict", host.toString(), mod.toString());

        assertTrue(lenient.out().contains("strict=false"), "宽松档必须走到注入装配: " + lenient.out());
        assertTrue(strict.out().contains("strict=true"), "严格档必须走到注入装配: " + strict.out());

        assertTrue(count(lenient, "absent ", GAP) >= 1,
                "宽松档：这条缺口记成缺席（SKIPPED），玩家少一处功能但知情。实际输出: " + lenient.out());
        assertTrue(count(lenient, "injection ", GAP) == 0,
                "宽松档：同一个码不许同时出现在拒绝行里: " + lenient.out());
        assertTrue(count(strict, "injection ", GAP) >= 1,
                "严格档：同一条缺口必须变成拒绝，而且码不变。实际输出: " + strict.out());
        assertTrue(count(strict, "absent ", GAP) == 0,
                "严格档：它已经不是缺席了: " + strict.out());
    }

    private static long count(Captured captured, String prefix, String code) {
        return captured.out().lines()
                .filter(line -> line.startsWith(prefix) && line.contains(code))
                .count();
    }

    private static Path hostJar(Path directory) throws IOException {
        return ModJarBuilder.write(directory.resolve("host"), "host.jar",
                Map.of(HOST_ENTRY, ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient")));
    }

    /**
     * 合成制品：一个混合类，两处声明——普通 {@code @At("RETURN")} 与带 {@code @At.desc} 的能力缺口。
     *
     * <p>为什么必须走整条产品路（{@code LoaderMain --run}）：这条要断的是引擎在**装配之后**对台账做的判定，
     * 只有真的把制品喂进转换、预检与装配才成立。
     */
    private static Path probeMod(Path directory) throws IOException {
        String metadata = String.join("\n",
                "{",
                "  \"schemaVersion\": 1,",
                "  \"id\": \"strictprobe\",",
                "  \"version\": \"1.0.0\",",
                "  \"name\": \"Strict Probe\",",
                "  \"mixins\": [\"strictprobe.mixins.json\"],",
                "  \"depends\": {",
                "    \"minecraft\": \">=1.20 <1.21\",",
                "    \"fabricloader\": \">=0.15.0\"",
                "  }",
                "}",
                "");
        String mixinConfig = String.join("\n",
                "{",
                "  \"package\": \"com.example.mixin\",",
                "  \"mixins\": [\"AtDescMixin\"]",
                "}",
                "");
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", metadata.getBytes(StandardCharsets.UTF_8));
        entries.put("strictprobe.mixins.json", mixinConfig.getBytes(StandardCharsets.UTF_8));
        entries.put("com/example/mixin/AtDescMixin.class",
                ModJarBuilder.classBytes("com.example.mixin.AtDescMixin"));
        return ModJarBuilder.write(directory.resolve("mods"), "strictprobe-1.0.0.jar", entries);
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
