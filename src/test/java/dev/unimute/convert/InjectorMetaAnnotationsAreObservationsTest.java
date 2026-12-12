package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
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
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 三个<b>不是注入器</b>的 Mixin 家族注解落观测桶，两个真缺口留在缺口桶。
 *
 * <p>为什么这一刀值钱：`MIXIN_INJECTOR_UNSUPPORTED` 这顶帽子底下混装了三样东西 —— 真注入器、
 * 已实现却重复记账的、以及根本不是注入器的元注解。第三种被记成我方债时，玩家会看到「加载器没实现」
 * 而事实是我们照做了（{@code @Coerce} 的宽返回、{@code @Group} 的编组撤销都在注入层实现了），
 * 那件制品也因此被按「有缺口」计、不进通过率分子。
 *
 * <p>两条边界都钉住：
 *
 * <ol>
 *   <li><b>摘掉的同时必须留痕</b>：{@code @Dynamic} 的语义是「抑制目标成员缺失检查」，而<b>我们没有实现</b>这项抑制，
 *       所以它只能进观测桶、不能消失 —— 这条断言防的正是「摘了以后什么都不留」；</li>
 *   <li><b>不许顺手多摘</b>：{@code @Intrinsic}（整方法体替换）与 {@code @Implements}（接口注入的注解通道）
 *       都是真没承载的，必须继续出缺口。</li>
 * </ol>
 */
class InjectorMetaAnnotationsAreObservationsTest {

    @ParameterizedTest
    @ValueSource(strings = {"Coerce", "Group", "Dynamic"})
    void metaAnnotationIsRecordedAsAnObservationAndNotAsAnInjectorGap(String annotation, @TempDir Path directory)
            throws IOException {
        Path jar = write(directory, annotation);

        FabricConverter.Outcome.Converted converted =
                assertInstanceOf(FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));

        List<String> codes = converted.gaps().stream().map(CapabilityGap::code).toList();
        assertTrue(
                !codes.contains("MIXIN_INJECTOR_UNSUPPORTED"),
                "@" + annotation + " 不是注入器（语义在注入层已按它执行），不该再挂注入器缺口，实际: " + codes);

        List<String> observed = converted.observations().stream()
                .map(dev.unimute.ir.UmIr.UnmappedDeclaration::declaration)
                .toList();
        assertTrue(
                observed.contains(annotation),
                "@" + annotation + " 摘出缺口桶之后必须留痕（观测桶），否则就是从「记假债」退化成「静默」，实际观测: "
                        + observed);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Intrinsic", "Implements"})
    void genuinelyUnimplementedFamiliesKeepTheirGap(String annotation, @TempDir Path directory) throws IOException {
        Path jar = write(directory, annotation);

        FabricConverter.Outcome.Converted converted =
                assertInstanceOf(FabricConverter.Outcome.Converted.class, new FabricConverter().convert(jar));

        List<String> codes = converted.gaps().stream().map(CapabilityGap::code).toList();
        assertTrue(
                codes.contains("MIXIN_INJECTOR_UNSUPPORTED"),
                "@" + annotation + " 是真没承载的家族（整方法体替换 / 接口注入的注解通道无人消费），"
                        + "不许被这一刀顺手摘掉，实际: " + codes);
        assertEquals(
                List.of(),
                converted.observations().stream()
                        .filter(item -> item.declaration().equals(annotation))
                        .toList(),
                "@" + annotation + " 是真缺口，不许同时进观测桶（两处都记等于报表侧无法归类）");
    }

    private static Path write(Path directory, String annotation) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", """
                {
                  "schemaVersion": 1,
                  "id": "metamod",
                  "version": "1.0.0",
                  "mixins": ["metamod.mixins.json"],
                  "depends": {"minecraft": "1.20.1"}
                }
                """.getBytes(StandardCharsets.UTF_8));
        entries.put("metamod.mixins.json", """
                {"package": "com.example.mixin", "mixins": ["MetaMixin"]}
                """.getBytes(StandardCharsets.UTF_8));
        entries.put("com/example/mixin/MetaMixin.class", mixinClass(annotation));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        Path jar = directory.resolve("metamod.jar");
        Files.write(jar, bytes.toByteArray());
        return jar;
    }

    /** 一个混入宿主的方法，方法上挂目标注解；注解只写 {@code method}（不写 slice/@At）。 */
    private static byte[] mixinClass(String annotation) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/example/mixin/MetaMixin", null, "java/lang/Object", null);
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
                handler.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/" + annotation + ";", true);
        injection.visit("method", "tick()V");
        injection.visitEnd();
        handler.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
