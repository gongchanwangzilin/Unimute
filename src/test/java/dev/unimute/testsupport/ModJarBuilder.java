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
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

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
                "minecraft": ">=1.20 <1.21",
                "fabricloader": ">=0.15.0"
              }
            }
            """;

    public static final String MINIMAL_MIXIN_CONFIG = """
            {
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
                "minecraft": ">=1.20 <1.21"
              }
            }
            """;

    public static final String OTHER_MIXIN_CONFIG = """
            {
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

    /** 与 minimalFabricMod 同一切片，但 Mixin 用 @Inject（INJECT 策略）：用来制造「只改一处注册」的 trace 差异。 */
    public static Path fabricModWithInjectStrategy(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", utf8("""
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
                    "minecraft": ">=1.20 <1.21",
                    "fabricloader": ">=0.15.0"
                  }
                }
                """));
        entries.put("examplemod.mixins.json", utf8("""
                {
                    "package": "com.example.mixin",
                  "mixins": ["InjectMixin"]
                }
                """));
        entries.put("com/example/mod/ExampleMod.class", classBytes("com.example.mod.ExampleMod"));
        entries.put("com/example/mixin/InjectMixin.class", classBytes("com.example.mixin.InjectMixin"));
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

    /**
     * NeoForge 的最小样本元数据：模组身份 + 一份 Mixin 配置 + 一条依赖声明。
     *
     * <p>{@code versionRange} 写的是 NeoForge 47.x 线 = MC 1.20.1，也就是我们支持的那一版。
     * 它原先写的是 {@code [21.1,22)}（NeoForge 21.1 线 = MC 1.21.1），于是十几个与版本无关的用例
     * 在版本闸上就被拒了，看上去像产品回归——**闸门是对的、夹具声明的是我们不支持的版本**。
     * 闸门本身仍有专门的守卫：{@code NeoForgeVersionLineGateTest} 用 21.1 线的制品钉住「必须拒」。
     */
    public static final String NEOFORGE_METADATA = """
            modLoader="javafml"
            loaderVersion="[4,)"
            license="MIT"

            [[mods]]
            modId="neomod"
            version="1.2.3"
            displayName="Neo Example Mod"

            [[mixins]]
            config="neomod.mixins.json"

            [[dependencies.neomod]]
            modId="neoforge"
            type="required"
            versionRange="[47.1,48)"
            """;

    public static final String NEOFORGE_TOML_ENTRY = "META-INF/neoforge.mods.toml";
    public static final String NEOFORGE_MIXIN_CONFIG_ENTRY = "neomod.mixins.json";
    public static final String MOD_ANNOTATION_DESCRIPTOR = "Lnet/neoforged/fml/common/Mod;";
    public static final String MANIFEST_ENTRY = "META-INF/MANIFEST.MF";

    /**
     * NeoForge 制品构造器：toml 文本与 {@code @Mod} 类的形态都可替换，其余条目固定为真实样例子集。
     *
     * <p>{@code @Mod} 类由 ASM 直接写成真实字节码（含类级注解与构造器方法表），不是测试伪造的字符串；
     * 测试类路径上没有 NeoForge 的注解类型，注解必须以字节码形态出现在制品里，转换器才读到与真实制品相同的形态。
     */
    public static final class NeoForgeSpec {

        private final String fileName;
        private final Map<String, byte[]> entries = new LinkedHashMap<>();

        private NeoForgeSpec(String fileName, String toml) {
            this.fileName = fileName;
            entries.put(NEOFORGE_TOML_ENTRY, utf8(toml));
        }

        /** 放一个带 {@code @Mod} 的类；{@code publicNoArgConstructor=false} 时只有 {@code <init>(String)V}。 */
        public NeoForgeSpec modClass(String className, String annotationValue, boolean publicNoArgConstructor) {
            return modClass(className, annotationValue, List.of(new ConstructorSpec(
                    true, publicNoArgConstructor ? "()V" : "(Ljava/lang/String;)V")));
        }

        /**
         * 放一个带 {@code @Mod} 的类，构造器表由调用方逐条给出——真实 NeoForge 模组的构造器带参数
         * （{@code IEventBus} / {@code ModContainer} / {@code Dist}），样本必须能写出同形字节码。
         */
        public NeoForgeSpec modClass(
                String className, String annotationValue, List<ConstructorSpec> constructors) {
            return modClass(className, annotationValue, constructors, List.of());
        }

        /** 带 {@code @Mod.dist} 的类：单侧声明写作 {@code CLIENT} / {@code DEDICATED_SERVER}。 */
        public NeoForgeSpec modClass(
                String className,
                String annotationValue,
                List<ConstructorSpec> constructors,
                List<String> distSides) {
            entries.put(
                    className.replace('.', '/') + ".class",
                    annotatedModClass(className, annotationValue, constructors, distSides));
            return this;
        }

        /** 写一份 {@code META-INF/MANIFEST.MF}，只带主节的 {@code Implementation-Version}。 */
        public NeoForgeSpec manifest(String implementationVersion) {
            entries.put(
                    MANIFEST_ENTRY,
                    utf8("Manifest-Version: 1.0\r\nImplementation-Version: " + implementationVersion + "\r\n\r\n"));
            return this;
        }

        /** 追加一个 UTF-8 文本条目（Mixin 配置、其它元数据等）。 */
        public NeoForgeSpec entry(String path, String text) {
            entries.put(path, utf8(text));
            return this;
        }

        /** 按类全限定名放置真实编译产物（例如 Mixin 类）。 */
        public NeoForgeSpec classEntry(String className) throws IOException {
            entries.put(className.replace('.', '/') + ".class", classBytes(className));
            return this;
        }

        public Path write(Path directory) throws IOException {
            return ModJarBuilder.write(directory, fileName, entries);
        }
    }

    /** 一个 NeoForge 样本：toml + 示例 Mixin 配置与 Mixin 类，{@code @Mod} 类由调用方给出。 */
    public static NeoForgeSpec neoForge(String fileName, String toml) throws IOException {
        return new NeoForgeSpec(fileName, toml)
                .entry(NEOFORGE_MIXIN_CONFIG_ENTRY, MINIMAL_MIXIN_CONFIG)
                .classEntry("com.example.mixin.ExampleMixin");
    }

    /** 一个构造器的形态：可见性与实测描述符。 */
    public record ConstructorSpec(boolean isPublic, String descriptor) {}

    private static byte[] annotatedModClass(
            String className,
            String annotationValue,
            List<ConstructorSpec> constructors,
            List<String> distSides) {
        String internalName = className.replace('.', '/');
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null, "java/lang/Object", null);
        AnnotationVisitor annotation = writer.visitAnnotation(MOD_ANNOTATION_DESCRIPTOR, true);
        if (annotationValue != null) {
            annotation.visit("value", annotationValue);
        }
        if (!distSides.isEmpty()) {
            AnnotationVisitor dist = annotation.visitArray("dist");
            for (String side : distSides) {
                dist.visitEnum(null, "Lnet/neoforged/api/distmarker/Dist;", side);
            }
            dist.visitEnd();
        }
        annotation.visitEnd();
        for (ConstructorSpec constructor : constructors) {
            int slots = 1;
            for (Type argument : Type.getArgumentTypes(constructor.descriptor())) {
                slots += argument.getSize();
            }
            MethodVisitor body = writer.visitMethod(
                    constructor.isPublic() ? Opcodes.ACC_PUBLIC : Opcodes.ACC_PRIVATE,
                    "<init>",
                    constructor.descriptor(),
                    null,
                    null);
            body.visitCode();
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            body.visitInsn(Opcodes.RETURN);
            body.visitMaxs(1, slots);
            body.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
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
                "com.example.other.mixin.OtherMixin",
                "com.example.mixin.InjectMixin");
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
