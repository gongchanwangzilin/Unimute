package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 宿主加载器解析模组类：**拿回来必须是模组加载器定义的那个实例**（同一个类型身份）。
 *
 * <p>为什么这条要单独验：Sodium 的真崩溃（2026-11-30）是 {@code @Overwrite} 把模组代码合进
 * {@code class_8251} 之后，那段字节在宿主加载器里解析 {@code me.jellysquid...VertexSorters}——
 * 宿主看不见模组，于是 {@code class_8251.<clinit>} → {@code ExceptionInInitializerError} →
 * {@code NoClassDefFoundError}。修法是让宿主加载器按名问到模组加载器，而不是复制字节：复制会让同一个类有
 * 两个类型身份，{@code instanceof} 静默失败。
 *
 * <p>这条用例验的是那条解析路径本身（同一个实例、未知名字仍是未命中、重名是冲突），**不验**完整启动里
 * {@code class_8251} 的注入体跑通——那要真制品与真启动，归主导者的验收批次。
 */
class HostClassLoaderModVisibilityTest {

    @Test
    void hostLoaderResolvesAModClassToTheModLoadersOwnInstance(@TempDir Path directory)
            throws IOException, ClassNotFoundException {
        Path hostJar = emptyHostJar(directory.resolve("host.jar"));
        Path modJar = ModJarBuilder.neoForge("probe.jar", ModJarBuilder.NEOFORGE_METADATA)
                .modClass("probe.ModOwned", "probe", true)
                .write(directory);

        try (HostClassLoader host = HostClassLoader.open(hostJar, Map.of());
                ModClassLoader mod = ModClassLoader.open("probe", modJar, host)) {
            host.exposeModClasses(Map.of("probe", mod));

            Class<?> viaMod = mod.load("probe.ModOwned");
            Class<?> viaHost = host.loadClass("probe.ModOwned");

            assertSame(viaMod, viaHost, "宿主加载器拿回来的必须是模组加载器定义的那一个实例，而不是第二份定义");
            assertSame(mod, viaHost.getClassLoader(), "类的定义者不能变成宿主加载器");
            assertEquals(java.util.List.of("probe"), host.exposedModIds());
        }
    }

    /**
     * 空输入的反面：新加的解析路径不许把「没有人声明这个名字」变成一次成功。
     *
     * <p>这是「输入为空会给出一个合法结论」那类缺陷的堵口——模组加载器已暴露、名字却不在任何制品里时，
     * 结果必须仍是 {@code ClassNotFoundException}。
     */
    @Test
    void aNameNoModOwnsIsStillAMiss(@TempDir Path directory) throws IOException {
        Path hostJar = emptyHostJar(directory.resolve("host.jar"));
        Path modJar = ModJarBuilder.neoForge("probe.jar", ModJarBuilder.NEOFORGE_METADATA)
                .modClass("probe.ModOwned", "probe", true)
                .write(directory);

        try (HostClassLoader host = HostClassLoader.open(hostJar, Map.of());
                ModClassLoader mod = ModClassLoader.open("probe", modJar, host)) {
            host.exposeModClasses(Map.of("probe", mod));
            assertThrows(ClassNotFoundException.class, () -> host.loadClass("probe.Absent"));
        }

        try (HostClassLoader host = HostClassLoader.open(hostJar, Map.of())) {
            assertTrue(host.exposedModIds().isEmpty(), "没接模组加载器时该名单为空，而不是一个假条目");
            assertThrows(ClassNotFoundException.class, () -> host.loadClass("probe.ModOwned"));
        }
    }

    /**
     * 两个模组声明同一个类名是冲突：先到者胜会让另一个模组的 {@code instanceof} 静默失效，
     * 而日志上什么都看不出来——所以带名字与两个模组 id 直接抛。
     */
    @Test
    void twoModsOwningTheSameClassNameIsAConflict(@TempDir Path directory) throws IOException {
        Path hostJar = emptyHostJar(directory.resolve("host.jar"));
        Path first = ModJarBuilder.neoForge("first.jar", ModJarBuilder.NEOFORGE_METADATA)
                .modClass("probe.ModOwned", "first", true)
                .write(directory);
        Path second = ModJarBuilder.neoForge("second.jar", ModJarBuilder.NEOFORGE_METADATA)
                .modClass("probe.ModOwned", "second", true)
                .write(directory);

        try (HostClassLoader host = HostClassLoader.open(hostJar, Map.of());
                ModClassLoader one = ModClassLoader.open("first", first, host);
                ModClassLoader two = ModClassLoader.open("second", second, host)) {
            Map<String, ModClassLoader> both = new LinkedHashMap<>();
            both.put("first", one);
            both.put("second", two);
            host.exposeModClasses(both);

            IllegalStateException conflict =
                    assertThrows(IllegalStateException.class, () -> host.loadClass("probe.ModOwned"));
            assertTrue(conflict.getMessage().contains("probe.ModOwned"), conflict.getMessage());
            assertTrue(conflict.getMessage().contains("first") && conflict.getMessage().contains("second"),
                    "冲突必须点名两个模组，否则读日志的人不知道去找谁：" + conflict.getMessage());
        }
    }

    /** 一个合法的空宿主 jar：只有清单，没有类条目（本条用例不验宿主字节从哪来）。 */
    private static Path emptyHostJar(Path jar) throws IOException {
        Files.createDirectories(jar.getParent());
        try (OutputStream out = Files.newOutputStream(jar);
                ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zip.write("Manifest-Version: 1.0\n".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return jar;
    }
}
