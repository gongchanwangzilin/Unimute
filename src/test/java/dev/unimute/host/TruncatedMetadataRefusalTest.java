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
 * 截断的 {@code fabric.mod.json} 必须走**拒绝**，不许冒到顶层崩成「加载器自身崩溃」。
 *
 * <p><b>它此前是怎么错的</b>：`LoaderClaims` 判定来源格式时要读 `fabric.mod.json`，而那次读取没有接住
 * 解析异常 → `JsonParseException` 冒到 `LoaderMain.execute` 被折成 `INTERNAL_DEFECT`，
 * 于是同一件坏制品在两个阶段得到**相反**的归属：转换期判 `MOD_METADATA_UNREADABLE`（模组缺陷），
 * 判定期判「我们崩了」（EXIT=3、无判决行）。玩家看到的是加载器崩了，而不是「这个模组的描述文件坏了」。
 *
 * <p><b>三项同看</b>（退出码 1 与 JVM 未捕获崩溃的退出码是同一个数，单看退出码分不清）：
 * 退出码 {@code EXIT_REFUSED}、stdout 有判决行 {@code REFUSED} 与码 {@code MOD_METADATA_UNREADABLE}、
 * 且没有 {@code Exception in thread "main"}。
 */
class TruncatedMetadataRefusalTest {

    private static final String HOST_ENTRY = "net/minecraft/client/MinecraftClient.class";

    /** 截断的 JSON：前缀合法、后半句没了——真实形态（下载中断、磁盘写坏）最常见的写法。 */
    private static final String TRUNCATED = "{\"schemaVersion\": 1, \"id\": \"broken\", ";

    @Test
    void truncatedFabricDescriptorIsRefusedAsUnreadableMetadata(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path broken = brokenMod(directory.resolve("mods"));

        Captured captured = capture(host.toString(), broken.toString());

        assertEquals(LoaderMain.EXIT_REFUSED, captured.exitCode(), "坏描述符是拒绝，不是加载器崩溃：" + captured);
        assertTrue(captured.out().contains("REFUSED"), "必须有判决行（没有判决行 = 没跑起来）：" + captured.out());
        assertTrue(
                captured.out().contains(dev.unimute.failure.Refusals.MOD_METADATA_UNREADABLE),
                "码必须是 MOD_METADATA_UNREADABLE（模组缺陷那一侧）：" + captured.out());
        assertFalse(
                captured.out().contains("Exception in thread \"main\""),
                "堆栈冒到顶层就等于崩了，无论退出码是几：" + captured.out());
        assertFalse(
                captured.err().contains("Exception in thread \"main\""),
                "stderr 里也不许出现未捕获异常：" + captured.err());
    }

    private static Path brokenMod(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", TRUNCATED.getBytes(StandardCharsets.UTF_8));
        entries.put("com/example/mod/ExampleMod.class", ModJarBuilder.classBytes("com.example.mod.ExampleMod"));
        Files.createDirectories(directory);
        return ModJarBuilder.write(directory, "broken-metadata.jar", entries);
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
        Files.createDirectories(directory);
        return ModJarBuilder.write(directory, "host.jar", entries);
    }
}
