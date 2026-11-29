package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.testsupport.ModJarBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 实质化判据必须查「顶层 + 嵌套 jar」，不能只查顶层条目。
 *
 * <p>Fabric 的 JiJ（{@code META-INF/jars/*.jar}）在生态里合法且常见，描述符指向的类落在嵌套容器里时，
 * 只查顶层会把它判成「实体一个都不在制品里」→ {@code MOD_METADATA_MISSING}，那是把正常模组判死。
 * 这条判据此前还因为路径拼成 {@code package + "." + name} 而永远查到空，等于从没生效过——
 * 两个方向各配一条用例：该放的放过去，该拒的仍拒绝。
 */
class LoaderClaimsNestedSubstantiationTest {

    private static final String MIXIN_CLASS_ENTRY = "com/example/mixin/ExampleMixin.class";

    /** 入口点类只在嵌套 jar 里：仍然算实质化。 */
    @Test
    void entrypointClassInsideANestedJarStillSubstantiates(@TempDir Path directory) throws IOException {
        Path mod = write(directory.resolve("mods"), "nestedmod-1.0.0.jar", Map.of(
                "fabric.mod.json", """
                        {
                          "schemaVersion": 1,
                          "id": "nestedmod",
                          "version": "1.0.0",
                          "entrypoints": {"main": ["com.example.mod.ExampleMod"]}
                        }
                        """.getBytes(StandardCharsets.UTF_8),
                "META-INF/jars/inner.jar", innerJar("com/example/mod/ExampleMod.class")));

        LoaderClaims.Selection selection = LoaderClaims.select(SourceJar.read(mod) instanceof SourceJar.Outcome.Opened opened
                ? opened.jar()
                : throwUnreadable());

        LoaderClaims.Chosen chosen = assertInstanceOf(LoaderClaims.Chosen.class, selection);
        assertEquals(LoaderClaims.Format.FABRIC, chosen.format());
        assertTrue(
                chosen.claims().get(0).substantiated(),
                "嵌套 jar 里的入口点类必须被认成实体落地: " + chosen.claims().get(0).evidence());
    }

    /** 一份「指了东西但顶层与嵌套都没有」的桩描述符仍不许算实质化。 */
    @Test
    void stubDescriptorStillDoesNotSubstantiate(@TempDir Path directory) throws IOException {
        Path mod = ModJarBuilder.write(
                directory.resolve("mods"),
                "stubmod-1.0.0.jar",
                Map.of(
                        "fabric.mod.json",
                        """
                        {
                          "schemaVersion": 1,
                          "id": "stubmod",
                          "version": "1.0.0",
                          "entrypoints": {"main": ["com.example.mod.Absent"]}
                        }
                        """.getBytes(StandardCharsets.UTF_8)));

        LoaderClaims.Selection selection = LoaderClaims.select(SourceJar.read(mod) instanceof SourceJar.Outcome.Opened opened
                ? opened.jar()
                : throwUnreadable());

        LoaderClaims.Unsubstantiated unsubstantiated = assertInstanceOf(LoaderClaims.Unsubstantiated.class, selection);
        assertTrue(unsubstantiated.detail().contains("实质化"), unsubstantiated.detail());
    }

    private static SourceJar throwUnreadable() {
        throw new IllegalStateException("测试制品必须可读，读不出来说明构造写错了");
    }

    private static byte[] innerJar(String classEntry) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(buffer)) {
            zip.putNextEntry(new ZipEntry(classEntry));
            zip.write(ModJarBuilder.classBytes("com.example.mixin.ExampleMixin"));
            zip.closeEntry();
        }
        return buffer.toByteArray();
    }

    private static Path write(Path directory, String fileName, Map<String, byte[]> entries) throws IOException {
        Files.createDirectories(directory);
        Path jar = directory.resolve(fileName);
        long fixedTime = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli();
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (Map.Entry<String, byte[]> entry : new LinkedHashMap<>(entries).entrySet()) {
                ZipEntry zipEntry = new ZipEntry(entry.getKey());
                zipEntry.setTime(fixedTime);
                zip.putNextEntry(zipEntry);
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return jar;
    }
}
