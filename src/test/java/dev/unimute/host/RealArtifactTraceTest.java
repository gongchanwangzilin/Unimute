package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.contract.ClauseRegistry;
import dev.unimute.failure.FailureKind;
import dev.unimute.schema.JsonSchemaLite;
import dev.unimute.testsupport.HostViews;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 第八轮：第七轮的判据必须在**真实制品**上成立，而不只是合成 fixture。
 *
 * <p>四条断言：落盘 trace 与现场重跑逐字节一致；同一制品两次运行相同；
 * 改一个契约无关字段（描述/显示名）trace 不变；改一个契约相关字段（模组标识）比对器指向 events 的第一处分歧。
 * 真实制品本身不入库，语料缺失时跳过；`UNIMUTE_REAL_MODS_STRICT=1` 时**失败**（经 {@link #requireCorpus}，
 * 不是 abort——abort 在 Gradle 里记成 skipped，「没跑」会被读成「通过」）。
 */
class RealArtifactTraceTest {

    private static final Path REPOSITORY_ROOT = ClauseRegistry.resolveRepositoryRoot();
    private static final Path CORPUS = Path.of(System.getProperty("user.home"), ".capy", "work", "round4", "mods");
    private static final Path TRACE_DIR = REPOSITORY_ROOT.resolve("records/round8/traces");
    private static final boolean STRICT = "1".equals(System.getenv("UNIMUTE_REAL_MODS_STRICT"));

    private static final String CLOTH_CONFIG = "cloth-config-15.0.140-neoforge.jar";
    private static final String FERRITE = "ferritecore-7.0.3-fabric.jar";
    private static final String FORGE_CONFIG_API_PORT = "ForgeConfigAPIPort-v21.1.6-1.21.1-Forge.jar";
    private static final String JADE = "Jade-1.21.1-NeoForge-15.10.6.jar";

    @Test
    void goldenTracesMatchAFreshRun(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory);
        List<Path> goldenFiles = traceFiles();
        assertEquals(4, goldenFiles.size(), "第八轮应有四份真实制品 trace（cloth-config / ferritecore / ForgeConfigAPIPort / Jade）");

        for (Path goldenFile : goldenFiles) {
            JsonNode golden = JsonSchemaLite.readJson(goldenFile);
            String artifact = golden.path("artifact").asText();
            Path jar = corpusJar(artifact);
            assertEquals(golden.path("sha256").asText(), sha256(jar),
                    "trace 文件头的 sha256 必须是现场算出的制品哈希: " + artifact);

            LoadTrace recorded = LoadTrace.fromJson(golden.path("trace"));
            LoadTrace fresh = runKernel(jar, host);

            assertEquals(recorded.canonicalJson(), fresh.canonicalJson(),
                    "落盘 trace 必须与现场重跑逐字节一致: " + artifact);
            assertEquals(List.of(), JsonSchemaLite.validate(
                            REPOSITORY_ROOT.resolve("schema/runtime-trace-v1.schema.json"), fresh.toJson()),
                    "trace 必须符合 schema: " + artifact);
            assertTrue(!recorded.canonicalJson().contains(directory.toString()), "trace 不得出现绝对路径");
        }
    }

    @Test
    void forgeArtifactIsRefusedInsideTheTraceAtConvert(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory);
        RuntimeKernel.Outcome.Refused refused = assertInstanceOf(
                RuntimeKernel.Outcome.Refused.class,
                RuntimeKernel.run(List.of(corpusJar(FORGE_CONFIG_API_PORT)), HostViews.fromJar(host), 2));

        assertEquals(List.of("DISCOVER", "CONVERT"), refused.trace().phases(),
                "Forge 制品在 CONVERT 就被判 UNMAPPED_DECLARATIONS：阶段序列停在做出判断的那一步");
        LoadTrace.RefusalEntry refusal = refused.trace().refusals().get(0);
        assertEquals("UNMAPPED_DECLARATIONS", refusal.code());
        assertEquals(FailureKind.LOADER_DEFECT.name(), refusal.kind(),
                "制品合法、缺的是搬运能力，不是模组缺陷");
        assertEquals("CLS-006", refusal.clause());
        assertTrue(refused.trace().events().contains(
                        new LoadTrace.TraceEvent("CONVERT", "REFUSED", "UNMAPPED_DECLARATIONS")),
                "拒绝必须作为 REFUSED 事件出现在 trace 尾部，而不是异常退出或空 trace: " + refused.trace().events());
        assertEquals(List.of(), refused.trace().registry(), "拒绝的运行不产生注册表");
    }

    @Test
    void sameArtifactTwiceIsByteIdentical(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory);
        Path jar = corpusJar(CLOTH_CONFIG);

        LoadTrace first = runKernel(jar, host);
        LoadTrace second = runKernel(jar, host);

        assertEquals(first.canonicalJson(), second.canonicalJson(), "同一真实制品两次运行必须逐字节相同");
        assertEquals(List.of(), TraceDiffer.firstDivergence(first, second).stream().toList());
    }

    @Test
    void harmlessMetadataChangeKeepsTheTraceIdentical(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory);
        Path original = corpusJar(CLOTH_CONFIG);
        Path patched = repack(original, directory.resolve("patched"), text -> text
                .replace("displayName = \"Cloth Config v15 API\"", "displayName = \"Cloth Config v15 API (patched)\"")
                .replace("An API for config screens.", "An API for config screens, with a different description."));

        LoadTrace before = runKernel(original, host);
        LoadTrace after = runKernel(patched, host);

        assertTrue(!sha256(original).equals(sha256(patched)), "patch 必须真的改动了制品字节，否则这条断言没意义");
        assertEquals(before.inputs().get(0).sha256(), sha256(original));
        assertTrue(!before.canonicalJson().equals(after.canonicalJson()),
                "制品字节变了，inputs 的 sha256 必须跟着变（第十轮：trace 要覆盖内容，不只是声明形状）");
        assertEquals(before.phases(), after.phases(), "契约无关字段不得影响阶段序列");
        assertEquals(before.events(), after.events(), "契约无关字段不得影响事件分发序列");
        assertEquals(before.registry(), after.registry(), "契约无关字段不得影响注册表");
        assertEquals(before.ticks(), after.ticks(), "契约无关字段不得影响 tick 摘要");
        assertEquals(before.inputs().get(0).modId(), after.inputs().get(0).modId(),
                "描述与显示名不改变模组标识，inputs 的身份部分必须一致");
    }

    @Test
    void contractRelevantChangeMovesTheDivergenceIntoEvents(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory);
        Path original = corpusJar(CLOTH_CONFIG);
        Path patched = repackSameLength(original, directory.resolve("renamed"), "cloth_config", "cloth_confiy");

        LoadTrace before = runKernel(original, host);
        LoadTrace after = runKernel(patched, host);

        TraceDiffer.Divergence divergence =
                TraceDiffer.firstDivergence(before, after).orElseThrow();

        assertEquals("inputs", divergence.section(),
                "模组标识是契约相关字段，且制品字节也变了：第一处分歧落在 inputs: " + divergence.describe());
        assertTrue(divergence.expected().contains("cloth_config"), divergence.expected());
        assertTrue(divergence.actual().contains("cloth_confiy"), divergence.actual());

        // 把 inputs 对齐后，差异必须继续出现在事件序列里——证明契约相关改动不止于哈希
        LoadTrace left = new LoadTrace(before.traceVersion(), after.inputs(), before.phases(), before.events(),
                before.refusals(), before.registry(), before.ticks());
        TraceDiffer.Divergence events = TraceDiffer.firstDivergence(left, after).orElseThrow();
        assertEquals("events", events.section(), "对齐 inputs 之后第一处分歧必须落在事件序列");
        assertTrue(events.expected().contains("cloth_config"), events.expected());
        assertTrue(events.actual().contains("cloth_confiy"), events.actual());
    }

    private static LoadTrace traceOf(RuntimeKernel.Outcome outcome) {
        if (outcome instanceof RuntimeKernel.Outcome.Traced traced) {
            return traced.trace();
        }
        if (outcome instanceof RuntimeKernel.Outcome.Refused refused) {
            return refused.trace();
        }
        throw new IllegalStateException("未登记的内核结果类型: " + outcome);
    }

    private static LoadTrace runKernel(Path jar, Path host) throws IOException {
        return traceOf(RuntimeKernel.run(List.of(jar), HostViews.fromJar(host), 2));
    }

    private static Path corpusJar(String artifact) {
        Path jar = CORPUS.resolve(artifact);
        boolean present = Files.isRegularFile(jar);
        requireCorpus(present, jar);
        return jar;
    }

    private static List<Path> traceFiles() throws IOException {
        List<Path> files = new ArrayList<>();
        try (var stream = Files.list(TRACE_DIR)) {
            stream.filter(path -> path.toString().endsWith(".json")).sorted().forEach(files::add);
        }
        for (Path file : files) {
            String artifact = JsonSchemaLite.readJson(file).path("artifact").asText("");
            requireCorpus(Files.isRegularFile(CORPUS.resolve(artifact)), CORPUS.resolve(artifact));
        }
        return files;
    }

    /**
     * 语料缺席时的唯一出口：宽容模式跳过，**严格模式失败**。
     *
     * <p>此前两处都写 {@code Assumptions.assumeTrue(present || !STRICT, …)}——严格模式下也是
     * {@code TestAbortedException}，Gradle 记成 skipped。于是「设了 STRICT 想抓语料缺失」的人
     * 拿到一片绿，读到的却是「没跑」，而不是「跑了、缺东西」。这正是我们自己禁止的形态：
     * 「没跑」不许被读成「通过」。
     */
    private static void requireCorpus(boolean present, Path where) {
        if (present) {
            return;
        }
        if (STRICT) {
            Assertions.fail("真实制品语料缺失: " + where + "（UNIMUTE_REAL_MODS_STRICT=1）——"
                    + "严格模式下缺席是失败，不是跳过");
        }
        Assumptions.assumeTrue(false, "真实制品语料缺失: " + where);
    }

    /** 打一个「补丁 jar」：只改一个条目，其余字节与顺序保持不变，文件名与原件相同。 */
    private static Path repack(Path source, Path targetDirectory, java.util.function.UnaryOperator<String> patch)
            throws IOException {
        Map<String, byte[]> entries = readEntries(source);
        assertEquals(true, entries.containsKey("META-INF/neoforge.mods.toml"),
                "cloth-config 的声明必须来自 META-INF/neoforge.mods.toml");
        entries.put("META-INF/neoforge.mods.toml",
                patch.apply(new String(entries.get("META-INF/neoforge.mods.toml"), StandardCharsets.UTF_8))
                        .getBytes(StandardCharsets.UTF_8));

        Files.createDirectories(targetDirectory);
        Path target = targetDirectory.resolve(source.getFileName().toString());
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(target))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                ZipEntry zipEntry = new ZipEntry(entry.getKey());
                zipEntry.setTime(0L);
                zip.putNextEntry(zipEntry);
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return target;
    }

    /**
     * 打一个「改一个契约相关字段」的补丁 jar：把等长的模组标识同时改在声明文件与 class 常量池里。
     * 等长替换保证 class 文件仍然合法——这样两次运行都走完全程，差异只落在事件序列上。
     */
    private static Path repackSameLength(Path source, Path targetDirectory, String from, String to)
            throws IOException {
        assertEquals(from.length(), to.length(), "等长替换是 class 常量池仍合法的前提");
        Map<String, byte[]> entries = readEntries(source);
        byte[] needle = from.getBytes(StandardCharsets.UTF_8);
        byte[] replacement = to.getBytes(StandardCharsets.UTF_8);
        for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
            entries.put(entry.getKey(), replaceAll(entry.getValue(), needle, replacement));
        }
        return write(targetDirectory, source.getFileName().toString(), entries);
    }

    private static byte[] replaceAll(byte[] haystack, byte[] needle, byte[] replacement) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(haystack.length);
        int index = 0;
        while (index < haystack.length) {
            if (matchesAt(haystack, index, needle)) {
                out.write(replacement, 0, replacement.length);
                index += needle.length;
            } else {
                out.write(haystack[index]);
                index++;
            }
        }
        return out.toByteArray();
    }

    private static boolean matchesAt(byte[] haystack, int offset, byte[] needle) {
        if (offset + needle.length > haystack.length) {
            return false;
        }
        for (int index = 0; index < needle.length; index++) {
            if (haystack[offset + index] != needle[index]) {
                return false;
            }
        }
        return true;
    }

    private static Map<String, byte[]> readEntries(Path source) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(source), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                zip.transferTo(buffer);
                entries.put(entry.getName(), buffer.toByteArray());
            }
        }
        return entries;
    }

    private static Path write(Path targetDirectory, String fileName, Map<String, byte[]> entries) throws IOException {
        Files.createDirectories(targetDirectory);
        Path target = targetDirectory.resolve(fileName);
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(target))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                ZipEntry zipEntry = new ZipEntry(entry.getKey());
                zipEntry.setTime(0L);
                zip.putNextEntry(zipEntry);
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return target;
    }

    private static Path hostJar(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("net/minecraft/client/MinecraftClient.class",
                ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient"));
        return ModJarBuilder.write(directory.resolve("host"), "host.jar", entries);
    }

    private static String sha256(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(Files.readAllBytes(file)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("JDK 必须提供 SHA-256", error);
        }
    }
}
