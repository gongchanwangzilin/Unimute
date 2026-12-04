package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGap;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * {@code mixinRequire.override} 的证据行必须说清那个计数要求是<b>谁给的</b>：制品写了
 * {@code injectors.defaultRequire}，就引它的原文；制品没写，就必须明说这个缺省 0 是我们按上游
 * {@code MixinConfig#defaultRequireValue} 填的。
 *
 * <p>来由：证据行此前一律写成「配置的 injectors.defaultRequire = 0」，于是**制品根本没写过这个键**时，
 * 我们等于替制品署名了一条它没有的声明。模组作者照着这行去查自己的配置会找不到，归因也就跟着错——
 * 那句话是给开发者复核用的，它必须指得出原文在哪里。
 *
 * <p>两条用例的唯一变量是「有没有 {@code injectors} 块」；注入点的 {@code require = 2} 与配置值不等，
 * 所以两条都产出同一条 {@code mixinRequire.override} 缺口，数值相同、措辞必须不同。
 */
class MixinRequireOverrideEvidenceTest {

    private static final String MIXIN_CONFIG_ENTRY = "requiremod.mixins.json";
    private static final String GAP_DECLARATION = "mixinRequire.override (" + MIXIN_CONFIG_ENTRY + ")";

    @Test
    void writtenDefaultRequireIsQuotedAsTheArtifactsOwnDeclaration(@TempDir Path directory) throws IOException {
        Evidence evidence = convert(directory, "declared.json", """
                {
                  "package": "com.example.mixin",
                  "mixins": ["RequireMixin"],
                  "injectors": {"defaultRequire": 0}
                }
                """);

        assertEquals(0, evidence.requiredCount(), "制品显式写的 0 落到 requiredCount");
        assertTrue(
                evidence.reason().contains("制品在 " + MIXIN_CONFIG_ENTRY + " 里写了 injectors.defaultRequire = 0"),
                "制品真写了这个键时证据行必须引它的原文，实际是: " + evidence.reason());
    }

    @Test
    void absentInjectorsBlockSaysTheZeroIsOurFilledUpstreamDefault(@TempDir Path directory) throws IOException {
        Evidence evidence = convert(directory, "absent.json", """
                {
                  "package": "com.example.mixin",
                  "mixins": ["RequireMixin"]
                }
                """);

        assertEquals(0, evidence.requiredCount(), "没写这个键时我们按上游缺省填 0");
        assertTrue(
                evidence.reason().contains("制品没有写 injectors.defaultRequire"),
                "没写这个键时证据行必须说清那个 0 是我们填的，实际是: " + evidence.reason());
        assertTrue(
                evidence.reason().contains("defaultRequireValue"),
                "填缺省时必须点出依据（上游 MixinConfig 的 defaultRequireValue），实际是: " + evidence.reason());
    }

    @Test
    void twoSourcesCarryTheSameNumberUnderDifferentWording(@TempDir Path directory) throws IOException {
        Evidence declared = convert(directory, "same-declared.json", """
                {
                  "package": "com.example.mixin",
                  "mixins": ["RequireMixin"],
                  "injectors": {"defaultRequire": 0}
                }
                """);
        Evidence absent = convert(directory, "same-absent.json", """
                {
                  "package": "com.example.mixin",
                  "mixins": ["RequireMixin"]
                }
                """);

        assertEquals(
                declared.requiredCount(),
                absent.requiredCount(),
                "两条来源算出来的计数要求必须相同——措辞分开是为了归因，不是为了改数值");
        assertNotEquals(
                declared.reason(),
                absent.reason(),
                "数值相同但来源不同，证据行不许长得一样：那正是把我们的缺省冒充成制品声明的地方");
    }

    private record Evidence(int requiredCount, String reason) {}

    private static Evidence convert(Path directory, String fileName, String mixinConfig) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", """
                {
                  "schemaVersion": 1,
                  "id": "requiremod",
                  "version": "1.0.0",
                  "entrypoints": {"main": ["com.example.RequireMod"]},
                  "mixins": ["%s"],
                  "depends": {"minecraft": "1.20.1"}
                }
                """.formatted(MIXIN_CONFIG_ENTRY).getBytes(StandardCharsets.UTF_8));
        entries.put(MIXIN_CONFIG_ENTRY, mixinConfig.getBytes(StandardCharsets.UTF_8));
        entries.put("com/example/RequireMod.class", plainClass());
        entries.put("com/example/mixin/RequireMixin.class", mixinClass());
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        Path jar = directory.resolve(fileName.replace(".json", ".jar"));
        Files.write(jar, bytes.toByteArray());

        FabricConverter.Outcome.Converted converted =
                assertInstanceOf(FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));
        assertEquals(1, converted.ir().mixins().size(), "样本里只有一份 mixin 配置");
        // 缺口台账把这条未承载声明折成 CapabilityGap：证据行就落在它的 reason 里，下游报表读的也是这一份。
        List<CapabilityGap> overrides = converted.gaps().stream()
                .filter(gap -> gap.declaration().startsWith(GAP_DECLARATION))
                .toList();
        assertEquals(1, overrides.size(), "@Inject(require = 2) 与配置值不等，必须产出一条计数覆盖缺口");
        return new Evidence(
                converted.ir().mixins().get(0).requiredCount(), overrides.get(0).reason());
    }

    private static byte[] plainClass() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/example/RequireMod", null, "java/lang/Object", null);
        MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(1, 1);
        init.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 真实注解形态：{@code @Mixin(targets=…)} 加一条 {@code @Inject(method = "tick()V", require = 2)}。 */
    private static byte[] mixinClass() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/example/mixin/RequireMixin", null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixin.visitArray("value");
        targets.visit(null, Type.getObjectType("net/minecraft/client/Minecraft"));
        targets.visitEnd();
        mixin.visitEnd();

        MethodVisitor handler = writer.visitMethod(Opcodes.ACC_PUBLIC, "handler", "()V", null, null);
        handler.visitCode();
        handler.visitInsn(Opcodes.RETURN);
        handler.visitMaxs(0, 1);
        AnnotationVisitor injection =
                handler.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        injection.visit("method", "tick()V");
        injection.visit("require", 2);
        injection.visitEnd();
        handler.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
