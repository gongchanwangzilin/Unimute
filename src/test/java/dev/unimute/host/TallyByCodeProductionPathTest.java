package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
 * 判决行旁边那一行 {@code tally-by-code …}：桶说「归谁」，码说「什么事」，两栏都要能读。
 *
 * <p>存在的理由：{@code RefusalTally#byCode()} 建了很久、只有测试在调，而**报表按码聚合时对不上**正是因为
 * 产品一个字节都没印过它。这一组钉两个方向：
 * <ul>
 *   <li>拒绝路径：码与它在这一批里的条数必须出现在 stdout，且与口令行里的码一致；</li>
 *   <li>放行路径：**0 条要自己说 0**——一行都不印的话，读的人分不清「没有拒绝」与「这一栏没接上」。</li>
 * </ul>
 *
 * <p>断言只认「码 + 条数」这个事实，不认它在第几行、前面还有哪些行：打印面的排布改一次不该让这条用例改。
 */
class TallyByCodeProductionPathTest {

    private static final String HOST_ENTRY = "net/minecraft/client/MinecraftClient.class";

    @Test
    void refusalPathPrintsEachRefusalCodeWithItsCount(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path broken = directory.resolve("mods/not-a-zip.jar");
        Files.createDirectories(broken.getParent());
        Files.writeString(broken, "这不是一个 zip", StandardCharsets.UTF_8);

        Captured captured = runLoaderMain(host.toString(), broken.toString());

        String code = codeOfRefusalLine(captured.out());
        assertFalse(code.isEmpty(), "这条路径必须先印出一条 refusal 行（本用例的输入是一个非 zip 制品）: "
                + captured.out());
        System.out.println("TALLY-BY-CODE-EVIDENCE exit=" + captured.exitCode() + " " + codeLine(captured.out()));
        assertEquals("tally-by-code " + code + "=1", codeLine(captured.out()),
                "码与条数必须成对出现：只有桶时读不出「到底是哪一类」，"
                        + "只有码时又分不清这是我们的债还是模组写错: " + captured.out());
    }

    @Test
    void cleanPlannedRunSaysZeroInsteadOfSayingNothing(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));

        Captured captured = runLoaderMain(host.toString(), mod.toString());

        assertEquals(LoaderMain.EXIT_PLANNED, captured.exitCode(),
                () -> "最小制品应当只判不装载并放行: " + captured.out());
        System.out.println("TALLY-BY-CODE-EVIDENCE exit=" + captured.exitCode() + " " + codeLine(captured.out()));
        assertTrue(codeLine(captured.out()).startsWith("tally-by-code none"),
                "0 条拒绝时这一栏必须自己说 0：不印的话读的人无法区分「没有拒绝」与「没接上」: "
                        + captured.out());
    }

    private static String codeLine(String out) {
        for (String line : out.split("\\R")) {
            if (line.startsWith("tally-by-code")) {
                return line.trim();
            }
        }
        return "";
    }

    /** 口令行形如 {@code refusal <桶>/<码> clause=… subject=… detail=…}，取第二格里的码。 */
    private static String codeOfRefusalLine(String out) {
        for (String line : out.split("\\R")) {
            if (line.startsWith("refusal ")) {
                String[] fields = line.trim().split("\\s+");
                if (fields.length > 1) {
                    int slash = fields[1].indexOf('/');
                    return slash < 0 ? fields[1] : fields[1].substring(slash + 1);
                }
            }
        }
        return "";
    }

    private static Path hostJar(Path directory) throws IOException {
        Files.createDirectories(directory);
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(HOST_ENTRY, ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient"));
        return ModJarBuilder.write(directory, "host.jar", entries);
    }

    private static Captured runLoaderMain(String... args) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        try (PrintStream outStream = new PrintStream(out, true, StandardCharsets.UTF_8);
                PrintStream errStream = new PrintStream(err, true, StandardCharsets.UTF_8)) {
            int exitCode = LoaderMain.run(args, outStream, errStream);
            return new Captured(exitCode, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
        }
    }

    private record Captured(int exitCode, String out, String err) {}
}
