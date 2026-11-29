package dev.unimute.convert.forge;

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
 * Forge 1.20.1 制品样本：{@code META-INF/mods.toml} + 由 ASM 直接写出的 {@code @Mod} 类字节码。
 *
 * <p>为什么注解必须是真实字节码：测试类路径上没有 Forge 的注解类型，只有让
 * {@code Lnet/minecraftforge/fml/common/Mod;} 出现在 class 文件的注解表里，转换器才读到与真实制品
 * 相同的形态（而不是测试自己伪造的字符串）。
 */
public final class ForgeTomlFixtures {

    private ForgeTomlFixtures() {}

    public static final String MODS_TOML_PATH = "META-INF/mods.toml";
    public static final String MANIFEST_PATH = "META-INF/MANIFEST.MF";
    public static final String MIXIN_CONFIG_PATH = "examplemod.forge.mixins.json";
    public static final String MOD_CLASS = "com.example.forge.ForgeExampleMod";
    public static final String MIXIN_CONFIG = """
            {
              "package": "com.example.mixin",
              "mixins": ["ExampleMixin"]
            }
            """;

    /** 最小合法元数据：身份 + 一条依赖 + 一份 Mixin 配置，形态取自真实 1.20.1 制品。 */
    public static final String MINIMAL_TOML = """
            modLoader="javafml"
            loaderVersion="[47,)"
            license="MIT"

            [[mods]]
            modId="exampleforge"
            version="1.0.0"
            displayName="Forge Example Mod"

            [[mixins]]
            config="examplemod.forge.mixins.json"

            [[dependencies.exampleforge]]
            modId="forge"
            mandatory=true
            versionRange="[47,)"
            ordering="NONE"
            side="BOTH"
            """;

    /** 一个构造器的形态：可见性与实测描述符。 */
    public record ConstructorSpec(boolean isPublic, String descriptor) {}

    /** 一份可拼装的制品：toml 与类清单都由调用方给出。 */
    public static final class Spec {

        private final String fileName;
        private final Map<String, byte[]> entries = new LinkedHashMap<>();

        Spec(String fileName, String toml) {
            this.fileName = fileName;
            entries.put(MODS_TOML_PATH, utf8(toml));
        }

        public Spec entry(String path, String text) {
            entries.put(path, utf8(text));
            return this;
        }

        /** 写一份只带主节 {@code Implementation-Version} 的 MANIFEST。 */
        public Spec manifest(String implementationVersion) {
            entries.put(
                    MANIFEST_PATH,
                    utf8("Manifest-Version: 1.0\r\nImplementation-Version: " + implementationVersion + "\r\n\r\n"));
            return this;
        }

        /**
         * 写一份由调用方给出的 MANIFEST 主节：每个元素是一条物理行（可以是 {@code MixinConfigs} 的续行，
         * 即以单个空格开头的行）。空行元素表示主节结束。
         */
        public Spec manifestLines(String... mainSectionLines) {
            String[] lines = new String[mainSectionLines.length + 1];
            lines[0] = "Manifest-Version: 1.0";
            System.arraycopy(mainSectionLines, 0, lines, 1, mainSectionLines.length);
            return manifestRaw(lines);
        }

        /**
         * 逐字节写主节：不补任何隐式属性行，用于构造畸形 MANIFEST。
         *
         * <p>「续行出现在任何属性之前」这种形态必须没有前置属性行才成立——补一行
         * {@code Manifest-Version} 会让那条续行变成它的续行，样本就不是要考的东西了。
         */
        public Spec manifestRaw(String... mainSectionLines) {
            StringBuilder manifest = new StringBuilder();
            for (String line : mainSectionLines) {
                manifest.append(line.replace("\n", "\r\n")).append("\r\n");
            }
            manifest.append("\r\n");
            entries.put(MANIFEST_PATH, utf8(manifest.toString()));
            return this;
        }

        /** 放一个带 {@code @Mod("modId")} 与指定构造器的类。 */
        public Spec modClass(String className, String annotationValue, List<ConstructorSpec> constructors) {
            entries.put(className.replace('.', '/') + ".class", annotatedModClass(className, annotationValue, constructors));
            return this;
        }

        /** 放一个真实编译产物（Mixin 类等）。 */
        public Spec classEntry(String className) throws IOException {
            entries.put(className.replace('.', '/') + ".class", ForgeTomlFixtures.classBytes(className));
            return this;
        }

        /** 放一段现造字节码：目标注解类型不在测试类路径上时（如成员级 Mixin 注解），只能直接写 class 文件。 */
        public Spec classBytes(String className, byte[] bytes) {
            entries.put(className.replace('.', '/') + ".class", bytes);
            return this;
        }

        public Path write(Path directory) throws IOException {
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
    }

    /** 标准样本：最小元数据 + 无参构造器的 {@code @Mod} 类 + 一份可解析的 Mixin 配置。 */
    public static Spec minimal(String fileName) throws IOException {
        return new Spec(fileName, MINIMAL_TOML)
                .entry(MIXIN_CONFIG_PATH, MIXIN_CONFIG)
                .classEntry("com.example.mixin.ExampleMixin")
                .modClass(MOD_CLASS, "exampleforge", List.of(new ConstructorSpec(true, "()V")));
    }

    public static Spec withToml(String fileName, String toml) throws IOException {
        return new Spec(fileName, toml);
    }

    private static byte[] annotatedModClass(
            String className, String annotationValue, List<ConstructorSpec> constructors) {
        String internalName = className.replace('.', '/');
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null, "java/lang/Object", null);
        AnnotationVisitor annotation = writer.visitAnnotation(ForgeModClass.MOD_ANNOTATION, true);
        if (annotationValue != null) {
            annotation.visit("value", annotationValue);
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
        try (InputStream stream = ForgeTomlFixtures.class.getClassLoader().getResourceAsStream(resource)) {
            if (stream == null) {
                throw new IllegalStateException("测试类不在类路径上: " + resource);
            }
            return stream.readAllBytes();
        }
    }

    public static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
