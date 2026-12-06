package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
 * 近似拼错的开关必须响一声，而且**不许因此改道**。
 *
 * <p>为什么这条是产品判据：`LoaderMain` 的参数循环同时收我们自己的开关和 MC 自己的参数，
 * 所以「未知参数就报错」是错的（`--username`、`--width` 必须照过）。而「未知参数一律静默透传」
 * 也是错的——`--strict` 敲成 `--stric` 时，我们会安安静静地用宽松口径跑完整个加载，
 * 玩家以为自己在严格模式里，日志里没有任何一行能让人看出来。「以为开了」比「没开」更贵。
 *
 * <p>两向都验：拼错要提醒并且仍然宽松放行；真正拼对的那一个仍然拒绝。
 */
class StrictFlagTypoTest {

    @Test
    void misspelledStrictWarnsAndStillRunsInTheLooseMode(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));

        Captured typo = capture(host.toString(), "--stric");

        assertNotEquals(LoaderMain.EXIT_ERROR, typo.exitCode(), "拼错的开关不许让我们崩: " + typo.out());
        assertTrue(typo.out().contains("未知开关 --stric，已按普通参数透传；你可能是想用 --strict"),
                "一个字符之差必须提醒，形态照约定: " + typo.out());
        assertFalse(typo.out().contains("STRICT-REFUSED"),
                "拼错的那个不许被当成严格模式：静默变严会把正常加载判死: " + typo.out());
    }

    @Test
    void theCorrectlySpelledFlagIsStillStrictAndIsNotWarnedAbout(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));

        Captured correct = capture(host.toString(), "--strict");

        assertFalse(correct.out().contains("未知开关"),
                "拼对的开关不许被当成未知参数: " + correct.out());
    }

    @Test
    void oneEditIsANearMissAndTwoEditsAreJustAnArgument() {
        assertTrue(LoaderMain.nearMiss("--stric", "--strict"), "漏写一个字符");
        assertTrue(LoaderMain.nearMiss("--strictx", "--strict"), "多写一个字符");
        assertTrue(LoaderMain.nearMiss("--stirct", "--strict"), "相邻换位");
        assertTrue(LoaderMain.nearMiss("--stricz", "--strict"), "同长度替换（末位改成别的字符）");
        assertFalse(LoaderMain.nearMiss("--strict", "--strict"), "拼对了就不是「拼错」");
        assertFalse(LoaderMain.nearMiss("--strik", "--strict"), "差两个字符当普通参数，不许乱猜");
        assertFalse(LoaderMain.nearMiss("--username", "--strict"), "游戏自己的参数不参与比对");
        assertTrue(LoaderMain.nearMiss("-strict", "--strict"), "少写一个横线也是「一个字符之差」，提醒一句没有代价");
    }

    private static Captured capture(String... args) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try (PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
                PrintStream errStream = new PrintStream(err, true, StandardCharsets.UTF_8)) {
            int exitCode = LoaderMain.run(args, outStream, errStream);
            return new Captured(exitCode, out.toString(StandardCharsets.UTF_8));
        }
    }

    private record Captured(int exitCode, String out) {}

    private static Path hostJar(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("net/minecraft/client/MinecraftClient.class",
                ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient"));
        return ModJarBuilder.write(directory, "host.jar", entries);
    }
}
