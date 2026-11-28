package dev.unimute.testsupport;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 构造真实的模组制品（jar）：条目为真实编译产物，以便 ASM 读到真实的注解字节码，
 * 而不是测试自己伪造的字符串。
 */
public final class ModJarBuilder {

    private ModJarBuilder() {}

    public static final String MINIMAL_METADATA = """
            {
              "schemaVersion": 1,
              "id": "examplemod",
              "version": "1.0.0",
              "name": "Example Mod",
              "entrypoints": {
                "main": ["com.example.mod.ExampleMod"]
              },
              "mixins": ["examplemod.mixins.json"],
              "depends": {
                "minecraft": ">=1.21 <1.22",
                "fabricloader": ">=0.15.0"
              }
            }
            """;

    public static final String MINIMAL_MIXIN_CONFIG = """
            {
              "required": true,
              "package": "com.example.mixin",
              "mixins": ["ExampleMixin"]
            }
            """;

    public static final String OTHER_METADATA = """
            {
              "schemaVersion": 1,
              "id": "othermod",
              "version": "2.0.0",
              "entrypoints": {
                "main": ["com.example.other.OtherMod"]
              },
              "mixins": ["othermod.mixins.json"],
              "depends": {
                "minecraft": ">=1.21 <1.22"
              }
            }
            """;

    public static final String OTHER_MIXIN_CONFIG = """
            {
              "required": true,
              "package": "com.example.other.mixin",
              "mixins": ["OtherMixin"]
            }
            """;

    public static Path minimalFabricMod(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", utf8(MINIMAL_METADATA));
        entries.put("examplemod.mixins.json", utf8(MINIMAL_MIXIN_CONFIG));
        entries.put("com/example/mod/ExampleMod.class", classBytes("com.example.mod.ExampleMod"));
        entries.put("com/example/mixin/ExampleMixin.class", classBytes("com.example.mixin.ExampleMixin"));
        return write(directory, "examplemod-1.0.0.jar", entries);
    }

    public static Path otherMod(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", utf8(OTHER_METADATA));
        entries.put("othermod.mixins.json", utf8(OTHER_MIXIN_CONFIG));
        entries.put("com/example/other/OtherMod.class", classBytes("com.example.other.OtherMod"));
        entries.put("com/example/other/mixin/OtherMixin.class", classBytes("com.example.other.mixin.OtherMixin"));
        return write(directory, "othermod-2.0.0.jar", entries);
    }

    /** 使用了 v1 未映射的 accessWidener 声明：必须被拒绝，而不是被静默忽略。 */
    public static Path fabricModWithAccessWidener(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        String metadata = MINIMAL_METADATA.replace(
                "\"mixins\": [\"examplemod.mixins.json\"],",
                "\"mixins\": [\"examplemod.mixins.json\"],\n  \"accessWidener\": \"examplemod.accesswidener\",");
        entries.put("fabric.mod.json", utf8(metadata));
        entries.put("examplemod.accesswidener", utf8("accessWidener v2 named\n"));
        entries.put("examplemod.mixins.json", utf8(MINIMAL_MIXIN_CONFIG));
        entries.put("com/example/mod/ExampleMod.class", classBytes("com.example.mod.ExampleMod"));
        entries.put("com/example/mixin/ExampleMixin.class", classBytes("com.example.mixin.ExampleMixin"));
        return write(directory, "examplemod-accesswidener-1.0.0.jar", entries);
    }

    /** 缺少必填字段 version：单制品缺陷。 */
    public static Path fabricModMissingVersion(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(
                "fabric.mod.json",
                utf8("""
                        {
                          "schemaVersion": 1,
                          "id": "examplemod",
                          "entrypoints": {"main": ["com.example.mod.ExampleMod"]}
                        }
                        """));
        entries.put("com/example/mod/ExampleMod.class", classBytes("com.example.mod.ExampleMod"));
        return write(directory, "examplemod-noversion-1.0.0.jar", entries);
    }

    /** Mixin 配置引用了制品内不存在的 Mixin 类：单制品缺陷。 */
    public static Path fabricModMissingMixinClass(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", utf8(MINIMAL_METADATA));
        entries.put("examplemod.mixins.json", utf8(MINIMAL_MIXIN_CONFIG));
        entries.put("com/example/mod/ExampleMod.class", classBytes("com.example.mod.ExampleMod"));
        return write(directory, "examplemod-missingmixin-1.0.0.jar", entries);
    }

    /** 选择器缺少方法描述符：v1 必须拒绝（不得猜测注入点）。 */
    public static Path fabricModWithAmbiguousSelector(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(
                "fabric.mod.json",
                utf8(MINIMAL_METADATA.replace("ExampleMixin", "AmbiguousMixin")));
        entries.put(
                "examplemod.mixins.json",
                utf8(MINIMAL_MIXIN_CONFIG.replace("ExampleMixin", "AmbiguousMixin")));
        entries.put("com/example/mod/ExampleMod.class", classBytes("com.example.mod.ExampleMod"));
        entries.put("com/example/mixin/AmbiguousMixin.class", classBytes("com.example.mixin.AmbiguousMixin"));
        return write(directory, "examplemod-ambiguous-1.0.0.jar", entries);
    }

    public static byte[] classBytes(String className) throws IOException {
        String resource = className.replace('.', '/') + ".class";
        try (InputStream stream = ModJarBuilder.class.getClassLoader().getResourceAsStream(resource)) {
            if (stream == null) {
                throw new IllegalStateException("测试类不在类路径上: " + resource);
            }
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            stream.transferTo(buffer);
            return buffer.toByteArray();
        }
    }

    public static Path write(Path directory, String fileName, Map<String, byte[]> entries) throws IOException {
        Files.createDirectories(directory);
        Path jar = directory.resolve(fileName);
        long fixedTime = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli();
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                ZipEntry zipEntry = new ZipEntry(entry.getKey());
                zipEntry.setTime(fixedTime);
                zip.putNextEntry(zipEntry);
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return jar;
    }

    public static List<String> allFixtureClasses() {
        return List.of(
                "com.example.mod.ExampleMod",
                "com.example.mixin.ExampleMixin",
                "com.example.mixin.AmbiguousMixin",
                "com.example.other.OtherMod",
                "com.example.other.mixin.OtherMixin");
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
