package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.cache.LoadCache;
import dev.unimute.preflight.host.HostNameMappings;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 投影持久化缓存的冷热一致性：
 *
 * <ol>
 *   <li>同一输入跑两次（第二次换一个新的表实例 = 真的第二次启动），字节必须逐字节相同，且第二次计一次命中；</li>
 *   <li>制品 sha 变了必须当未命中，不许把旧值当命中喂出去；</li>
 *   <li>缓存根来自覆盖键时，用户家目录下的生产缓存一个文件都不许被碰。</li>
 * </ol>
 */
class ProjectionCacheWarmColdTest {

    private static final String MOJMAP_KEY = "net/minecraft/resources/ResourceKey";

    private static final String INTERMEDIARY_KEY = "net/minecraft/class_5321";

    @TempDir
    Path directory;

    private String previousRoot;

    private List<Path> productionEntriesBefore;

    @BeforeEach
    void redirectCacheRoot() throws IOException {
        previousRoot = System.getProperty(LoadCache.ROOT_PROPERTY);
        System.setProperty(LoadCache.ROOT_PROPERTY, directory.resolve("cache").toString());
        productionEntriesBefore = entriesUnder(LoadCache.productionRoot());
        ModByteProjection.resetForTest();
    }

    @AfterEach
    void restore() throws IOException {
        ModByteProjection.resetForTest();
        if (previousRoot == null) {
            System.clearProperty(LoadCache.ROOT_PROPERTY);
        } else {
            System.setProperty(LoadCache.ROOT_PROPERTY, previousRoot);
        }
        assertEquals(
                productionEntriesBefore,
                entriesUnder(LoadCache.productionRoot()),
                "用例只许写覆盖根：生产缓存目录（用户家目录）一个文件都不许被碰");
    }

    @Test
    void secondStartupReusesTheSameBytesAndCountsAsAHit() throws IOException {
        installTable();
        Path artifact = directory.resolve("probe.jar");
        Files.write(artifact, new byte[]{1, 2, 3});
        ModByteProjection.installLoadCache(null);

        assertEquals(
                directory.resolve("cache"),
                ModByteProjection.cacheRootForTest().orElseThrow(),
                "覆盖键给了根目录时，装配必须用它，不许落到用户家目录");

        byte[] cold = ModByteProjection.project(referenceBytes(), "com.example.Probe", "probe", artifact);
        assertFalse(
                new String(cold, StandardCharsets.ISO_8859_1).contains("L" + MOJMAP_KEY + ";"),
                "第一次（冷）就要真的投影，否则这条用例证明不了冷热一致");
        assertTrue(ModByteProjection.summaryLine().contains("hits=0"), ModByteProjection.summaryLine());

        ModByteProjection.reloadProjectionForTest();
        byte[] warm = ModByteProjection.project(referenceBytes(), "com.example.Probe", "probe", artifact);

        assertArrayEquals(cold, warm, "同一输入第二次（热）必须逐字节相同");
        assertTrue(
                ModByteProjection.summaryLine().contains("hits=1"),
                "第二次必须走持久化缓存并计一次命中：" + ModByteProjection.summaryLine());
    }

    @Test
    void changedArtifactShaIsAMissNotAStaleHit() throws IOException {
        installTable();
        Path first = directory.resolve("first.jar");
        Files.write(first, new byte[]{1, 2, 3});
        Path changed = directory.resolve("changed.jar");
        Files.write(changed, new byte[]{1, 2, 4});
        ModByteProjection.installLoadCache(null);

        byte[] cold = ModByteProjection.project(referenceBytes(), "com.example.Probe", "probe", first);
        ModByteProjection.reloadProjectionForTest();
        assertArrayEquals(
                cold,
                ModByteProjection.project(referenceBytes(), "com.example.Probe", "probe", first),
                "同一制品的第二次必须命中同一份字节");
        String warmSummary = ModByteProjection.summaryLine();
        assertEquals(1, metric(warmSummary, "hits"), "第二次必须计一次命中：" + warmSummary);
        int missesAfterWarm = metric(warmSummary, "misses");

        ModByteProjection.reloadProjectionForTest();
        byte[] afterChange = ModByteProjection.project(referenceBytes(), "com.example.Probe", "probe", changed);
        String changedSummary = ModByteProjection.summaryLine();

        assertArrayEquals(cold, afterChange, "换了制品内容也必须重新算出同样正确的字节");
        assertEquals(1, metric(changedSummary, "hits"), "制品 sha 变了不许计命中：" + changedSummary);
        assertEquals(
                missesAfterWarm + 1,
                metric(changedSummary, "misses"),
                "换制品必须走一条新的键（未命中），不许命中旧记录：" + changedSummary);
    }

    /** 从启动摘要里读一项计数（{@code hits=N} / {@code misses=N} / {@code corrupt=N}）。 */
    private static int metric(String summaryLine, String name) {
        int marker = summaryLine.indexOf(name + "=");
        if (marker < 0) {
            return -1;
        }
        int start = marker + name.length() + 1;
        int end = start;
        while (end < summaryLine.length() && Character.isDigit(summaryLine.charAt(end))) {
            end++;
        }
        return Integer.parseInt(summaryLine.substring(start, end));
    }

    private void installTable() throws IOException {
        Path tiny = directory.resolve("map.tiny");
        Files.writeString(tiny, "tiny\t2\t0\tofficial\tmojmap\tintermediary\n"
                + "c\tacp\t" + MOJMAP_KEY + "\t" + INTERMEDIARY_KEY + "\n");
        HostNameMappings table =
                HostNameMappings.fromTinyV2AllPairs(tiny).pair("mojmap", "intermediary").orElseThrow();
        ModByteProjection.installTableForTest(table);
    }

    private static List<Path> entriesUnder(Path root) throws IOException {
        List<Path> entries = new ArrayList<>();
        if (!Files.isDirectory(root)) {
            return entries;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.forEach(entries::add);
        }
        entries.sort(java.util.Comparator.comparing(Path::toString));
        return entries;
    }

    /** 一个只有一处 mojmap 类型引用的类：字段声明 {@code ResourceKey key}。 */
    private static byte[] referenceBytes() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/example/Probe", null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PUBLIC, "key", "L" + MOJMAP_KEY + ";", null, null).visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
