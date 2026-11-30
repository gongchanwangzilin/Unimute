package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 注解家族分类：Mixin 家族里 v1 没实现的仍要拒绝，包外注解只留痕不拒绝。
 *
 * <p>字节码由 ASM 直接写出，因为要覆盖的注解（{@code @Generated}、混淆名标记 {@code net.minecraft.class_5996}、
 * mixinextras 的 {@code @WrapOperation}）不必真的在测试类路径上——判据是描述符前缀，不是类是否存在。
 */
class ReaderAnnotationFamilyTest {

    private static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String OVERWRITE = "Lorg/spongepowered/asm/mixin/Overwrite;";
    private static final String PSEUDO = "Lorg/spongepowered/asm/mixin/Pseudo;";
    private static final String WRAP_OPERATION =
            "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;";
    private static final String GENERATED = "Ljavax/annotation/processing/Generated;";
    private static final String DEPRECATED = "Ljava/lang/Deprecated;";
    private static final String YARN_MARKER = "Lnet/minecraft/class_5996;";
    private static final String API_STATUS = "Landroidx/annotation/ApiStatus$Internal;";
    private static final String FOREIGN_SHADOW = "Lcom/example/annotations/Shadow;";

    private static final String MIXIN_CLASS = "com.example.mixin.ReaderAnnotationMixin";
    private static final String MIXIN_ENTRY = "com/example/mixin/ReaderAnnotationMixin.class";
    private static final String TARGET = "net/minecraft/client/MinecraftClient";

    private static final String METADATA = """
            {
              "schemaVersion": 1,
              "id": "examplemod",
              "version": "1.0.0",
              "mixins": ["reader.mixins.json"]
            }
            """;

    private static final String MIXIN_CONFIG = """
            {
              "package": "com.example.mixin",
              "mixins": ["ReaderAnnotationMixin"]
            }
            """;

    @Test
    void foreignAnnotationsAreRecordedButNeverRefused() {
        MixinClassReader.Declared declared = MixinClassReader.read(
                MIXIN_CLASS, mixinBytes(List.of(GENERATED), List.of(DEPRECATED, YARN_MARKER), List.of(API_STATUS)));

        assertTrue(
                declared.unmappable().isEmpty(),
                () -> "非 Mixin 注解不是模组的声明，不得产生未映射声明: " + declared.unmappable());
        assertEquals(4, declared.ignoredAnnotations().size(), () -> "被忽略的注解必须全部留痕: "
                + declared.ignoredAnnotations());
        assertEquals(
                Set.of("Deprecated", "Generated", "ApiStatus$Internal", "class_5996"),
                declared.ignoredAnnotations().stream()
                        .map(MixinClassReader.IgnoredAnnotation::annotation)
                        .collect(Collectors.toCollection(TreeSet::new)));
        assertEquals(
                4,
                MixinClassReader.describe(declared).get("ignoredAnnotations"),
                "摘要必须把被忽略的注解计入，留痕不许静默");
    }

    @Test
    void ignoredAnnotationKeepsItsLocation() {
        MixinClassReader.Declared declared = MixinClassReader.read(
                MIXIN_CLASS,
                mixinBytes(List.of(GENERATED), List.of(DEPRECATED), List.of(API_STATUS), List.of(WRAP_OPERATION)));

        Map<String, String> locationByAnnotation = declared.ignoredAnnotations().stream()
                .collect(Collectors.toMap(
                        MixinClassReader.IgnoredAnnotation::annotation,
                        MixinClassReader.IgnoredAnnotation::location));
        assertEquals(MIXIN_CLASS + ".class", locationByAnnotation.get("Generated"));
        assertEquals(MIXIN_CLASS + "#tick()V@Deprecated", locationByAnnotation.get("Deprecated"));
        assertEquals(MIXIN_CLASS + "#cache", locationByAnnotation.get("ApiStatus$Internal"));
    }

    @Test
    void mixinFamilyAnnotationsStayUnmappedWithStableShortNames() {
        byte[] bytes = mixinBytes(List.of(PSEUDO), List.of(), List.of(), List.of(WRAP_OPERATION));

        MixinClassReader.Declared declared = MixinClassReader.read(MIXIN_CLASS, bytes);

        List<String> declarations = declared.unmappable().stream()
                .map(MixinClassReader.Unmapped::declaration)
                .toList();
        // @Pseudo 已被承载（`fb227396cc`/`2c85db0c2e`：它只是把目标类标成可缺席，UMIR 有对应插槽），
        // 所以它不再出现在这份「v1 未实现」清单里；留在清单里的只有真正没实现语义的 WrapOperation。
        assertEquals(List.of("WrapOperation"), declarations, "声明名必须是简短稳定名");
        for (MixinClassReader.Unmapped item : declared.unmappable()) {
            assertTrue(
                    item.reason().contains("Mixin 家族注解，v1 未实现"),
                    () -> "拒绝理由必须写明这是 Mixin 家族的未实现语义: " + item.reason());
        }
        assertTrue(declared.ignoredAnnotations().isEmpty(), "Mixin 家族注解不得落进被忽略清单");
    }

    @Test
    void mixinFamilyIsDecidedByPackageNotBySimpleName() {
        byte[] bytes = mixinBytes(List.of(FOREIGN_SHADOW), List.of(), List.of(), List.of());

        MixinClassReader.Declared declared = MixinClassReader.read(MIXIN_CLASS, bytes);

        assertTrue(declared.unmappable().isEmpty(), () -> "第三方同名注解没有 Mixin 语义: " + declared.unmappable());
        assertEquals(List.of("Shadow"), declared.ignoredAnnotations().stream()
                .map(MixinClassReader.IgnoredAnnotation::annotation)
                .toList());
        assertEquals(MIXIN_CLASS + ".class", declared.ignoredAnnotations().get(0).location());
    }

    @Test
    void mappedAnnotationsStillProduceInjections() {
        MixinClassReader.Declared declared =
                MixinClassReader.read(MIXIN_CLASS, mixinBytes(List.of(GENERATED), List.of(OVERWRITE), List.of()));

        assertEquals(List.of("net.minecraft.client.MinecraftClient"), declared.targetClasses());
        assertEquals(1, declared.injections().size());
        assertEquals("tick()V", declared.injections().get(0).targetMember());
        assertEquals(dev.unimute.ir.UmIr.InjectionStrategy.OVERWRITE, declared.injections().get(0).strategy());
    }

    @Test
    void artifactWithOnlyForeignAnnotationsConverts(@TempDir Path directory) throws IOException {
        Path jar = modJar(
                directory,
                mixinBytes(List.of(GENERATED), List.of(OVERWRITE, DEPRECATED, YARN_MARKER), List.of(API_STATUS)));

        FabricConverter.Outcome outcome = new FabricConverter().convert(jar);

        UmIr.Mod ir = assertInstanceOf(
                        FabricConverter.Outcome.Converted.class,
                        outcome,
                        () -> "@Generated/@Deprecated 这类注解不得再让整件制品被拒绝: " + outcome)
                .ir();
        assertTrue(ir.unmappedDeclarations().isEmpty(), () -> "不该留下未映射声明: " + ir.unmappedDeclarations());
        assertEquals(1, ir.mixins().get(0).mixins().get(0).injectionTargets().size(), "映射的注解照旧产出注入目标");
    }

    @Test
    void artifactWithUnimplementedMixinFamilyAnnotationIsACodedGap(@TempDir Path directory) throws IOException {
        Path jar = modJar(directory, mixinBytes(List.of(PSEUDO), List.of(), List.of(), List.of(WRAP_OPERATION)));

        // Mixin 家族的未实现注解是「我们没做到」而不是「模组写错」：按既定口径记缺口、继续加载、
        // 在启动摘要里点名，`--strict` 才中止。整件拒绝会把我们的欠账印到制品头上。
        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class,
                new FabricConverter().convert(jar),
                "未实现的 Mixin 家族注解是能力缺口，不是制品缺陷");

        assertTrue(
                converted.gaps().stream()
                        .anyMatch(gap -> gap.declaration().equals("WrapOperation")
                                && gap.code().equals("MIXIN_INJECTOR_UNSUPPORTED")),
                "缺口必须点名具体注解并带已登记的注入器码：" + converted.gaps());
        assertTrue(
                converted.gaps().stream().noneMatch(gap -> gap.declaration().equals("Pseudo")),
                "@Pseudo 已被承载，不该留缺口：" + converted.gaps());
        assertTrue(
                converted.ir().unmappedDeclarations().isEmpty(),
                "缺口不进 unmappedDeclarations：进了那栏就等于按 CLS-006 拒绝整件制品");
    }

    private static Path modJar(Path directory, byte[] mixinBytes) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", METADATA.getBytes(StandardCharsets.UTF_8));
        entries.put("reader.mixins.json", MIXIN_CONFIG.getBytes(StandardCharsets.UTF_8));
        entries.put(MIXIN_ENTRY, mixinBytes);
        return ModJarBuilder.write(directory, "reader-annotations.jar", entries);
    }

    /**
     * 一个真实的 Mixin 类：{@code @Mixin(MinecraftClient.class)}，{@code tick()V} 上挂方法级注解，
     * {@code cache} 字段上挂字段级注解，{@code wrap()V} 上挂第二个方法级注解。
     */
    private static byte[] mixinBytes(
            List<String> classAnnotations,
            List<String> tickAnnotations,
            List<String> fieldAnnotations) {
        return mixinBytes(classAnnotations, tickAnnotations, fieldAnnotations, List.of());
    }

    private static byte[] mixinBytes(
            List<String> classAnnotations,
            List<String> tickAnnotations,
            List<String> fieldAnnotations,
            List<String> wrapAnnotations) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V17, Opcodes.ACC_PUBLIC, MIXIN_CLASS.replace('.', '/'), null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation(MIXIN, false);
        AnnotationVisitor targets = mixin.visitArray("value");
        targets.visit(null, Type.getObjectType(TARGET));
        targets.visitEnd();
        mixin.visitEnd();
        annotate(writer::visitAnnotation, classAnnotations);

        FieldVisitor field = writer.visitField(Opcodes.ACC_PRIVATE, "cache", "Ljava/lang/Object;", null, null);
        annotate(field::visitAnnotation, fieldAnnotations);
        field.visitEnd();

        method(writer, "tick", tickAnnotations);
        method(writer, "wrap", wrapAnnotations);
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void method(ClassWriter writer, String name, List<String> annotations) {
        MethodVisitor visitor = writer.visitMethod(Opcodes.ACC_PUBLIC, name, "()V", null, null);
        annotate(visitor::visitAnnotation, annotations);
        visitor.visitCode();
        visitor.visitInsn(Opcodes.RETURN);
        visitor.visitMaxs(0, 1);
        visitor.visitEnd();
    }

    private interface AnnotationSink {
        AnnotationVisitor apply(String descriptor, boolean visible);
    }

    private static void annotate(AnnotationSink sink, List<String> descriptors) {
        for (String descriptor : descriptors) {
            sink.apply(descriptor, false).visitEnd();
        }
    }
}
