package dev.unimute.convert.member;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.convert.FabricConverter;
import dev.unimute.convert.MixinClassReader;
import dev.unimute.failure.FailureKind;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 成员级注解记载的最小用例：六个成员注解被读成四要素且四要素进入拒绝理由；
 * 同时钉住两条边界——记载<b>不放行</b>（CLS-006 仍整件拒绝），<b>不放宽</b>（不认识的成员注解与无描述符选择器照样被拒）。
 *
 * <p>「不放行」这条是第 14 轮分支打回的原因：UMIR v1 没有成员注解槽位、宿主也没有对应执行语义，
 * 把它们从 {@code unmappedDeclarations} 摘掉会让制品带着未执行的语义通过转换，属于静默丢错。
 */
class MemberAnnotationsTest {

    private static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String SHADOW = "Lorg/spongepowered/asm/mixin/Shadow;";
    private static final String UNIQUE = "Lorg/spongepowered/asm/mixin/Unique;";
    private static final String FINAL = "Lorg/spongepowered/asm/mixin/Final;";
    private static final String MUTABLE = "Lorg/spongepowered/asm/mixin/Mutable;";
    private static final String ACCESSOR = "Lorg/spongepowered/asm/mixin/gen/Accessor;";
    private static final String INVOKER = "Lorg/spongepowered/asm/mixin/gen/Invoker;";
    private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";

    private static final String MIXIN_CLASS = "com.example.mixin.MemberMixin";
    private static final String MIXIN_ENTRY = "com/example/mixin/MemberMixin.class";

    @Test
    void recordsTheSixMemberAnnotationsWithMemberDescriptorAndOrigin() {
        MemberAnnotations.Enrichment enrichment =
                MemberAnnotations.enrich("FABRIC", MIXIN_CLASS, MIXIN_ENTRY, memberAnnotationMixin());

        Set<String> kinds = new TreeSet<>();
        for (MemberAnnotations.MemberAnnotation member : enrichment.members()) {
            kinds.add(member.kind().annotationName());
        }
        assertEquals(
                Set.of("Shadow", "Unique", "Final", "Mutable", "Accessor", "Invoker"), kinds, "六个成员级注解必须全部被识别");

        MemberAnnotations.MemberAnnotation finalOnCount = enrichment.members().stream()
                .filter(member -> member.kind() == MemberAnnotations.Kind.FINAL)
                .findFirst()
                .orElseThrow(() -> new AssertionError("缺少 @Final 记载: " + enrichment.members()));
        assertEquals("count", finalOnCount.member());
        assertEquals("I", finalOnCount.descriptor());
        assertEquals(MIXIN_ENTRY, finalOnCount.origin().path());
        assertEquals(MIXIN_CLASS + "#count@Final", finalOnCount.origin().pointer());
        assertFalse(finalOnCount.onMethod(), "字段描述符不该被判成方法");

        MemberAnnotations.MemberAnnotation shadowMethod = enrichment.members().stream()
                .filter(member -> member.kind() == MemberAnnotations.Kind.SHADOW && member.onMethod())
                .findFirst()
                .orElseThrow(() -> new AssertionError("方法级 @Shadow 必须被单独记载: " + enrichment.members()));
        assertEquals("tickHook()V", shadowMethod.member() + shadowMethod.descriptor());
        assertEquals(MIXIN_CLASS + "#tickHook()V@Shadow", shadowMethod.origin().pointer());
    }

    /** 记载的价值落点：拒绝理由里必须能直接读出成员、描述符与制品位置，而不是只给一个注解名。 */
    @Test
    void memberAnnotationProvenanceReachesTheUnmappedReason() {
        MemberAnnotations.Enrichment enrichment =
                MemberAnnotations.enrich("FABRIC", MIXIN_CLASS, MIXIN_ENTRY, memberAnnotationMixin());

        MixinClassReader.Unmapped finalOnCount = enrichment.declared().unmappable().stream()
                .filter(item -> item.declaration().equals("Final") && item.location().equals(MIXIN_CLASS + "#count"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("字段级 @Final 必须仍在未映射清单里: "
                        + enrichment.declared().unmappable()));
        assertTrue(
                finalOnCount.reason().contains("成员 count"),
                () -> "理由必须写出成员名: " + finalOnCount.reason());
        assertTrue(
                finalOnCount.reason().contains("描述符 I"),
                () -> "理由必须写出成员描述符: " + finalOnCount.reason());
        assertTrue(
                finalOnCount.reason().contains(MIXIN_CLASS + "#count@Final"),
                () -> "理由必须写出溯源位置: " + finalOnCount.reason());

        MixinClassReader.Unmapped shadowOnHook = enrichment.declared().unmappable().stream()
                .filter(item -> item.declaration().equals("Shadow")
                        && item.location().equals(MIXIN_CLASS + "#tickHook()V@Shadow"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("方法级 @Shadow 必须仍在未映射清单里: "
                        + enrichment.declared().unmappable()));
        assertTrue(
                shadowOnHook.reason().contains("成员 tickHook") && shadowOnHook.reason().contains("描述符 ()V"),
                () -> "方法级理由必须写出成员与描述符: " + shadowOnHook.reason());
    }

    /** 记载不等于放行：六个注解照旧按 CLS-006 整件拒绝，未映射条目的声明名与数量与读取器一致。 */
    @Test
    void memberAnnotationsStillRefuseTheArtifactUnderCls006(@TempDir Path directory) throws IOException {
        MemberAnnotations.Enrichment enrichment =
                MemberAnnotations.enrich("FABRIC", MIXIN_CLASS, MIXIN_ENTRY, memberAnnotationMixin());
        Set<String> declarations = new TreeSet<>();
        for (MixinClassReader.Unmapped item : enrichment.declared().unmappable()) {
            declarations.add(item.declaration());
        }
        assertEquals(
                Set.of("Shadow", "Unique", "Final", "Mutable"),
                declarations,
                () -> "成员注解必须继续留在未映射清单里（写入器口径不变）: " + enrichment.declared().unmappable());
        assertTrue(
                enrichment.declared().injections().stream()
                        .anyMatch(injection -> injection.strategy() == UmIr.InjectionStrategy.ACCESSOR),
                () -> "@Accessor 的既有映射必须原样透传: " + enrichment.declared().injections());

        FabricConverter.Outcome outcome = new FabricConverter().convert(modJar(directory, memberAnnotationMixin()));
        FabricConverter.Outcome.Refused refused =
                assertInstanceOf(FabricConverter.Outcome.Refused.class, outcome, () -> "成员注解必须整件拒绝: " + outcome);
        assertEquals("UNMAPPED_DECLARATIONS", refused.refusal().code());
        assertEquals("CLS-006", refused.refusal().clause());
        assertEquals(FailureKind.LOADER_DEFECT, refused.refusal().kind());
        assertTrue(
                refused.refusal().detail().contains("成员 count") && refused.refusal().detail().contains("描述符 I"),
                () -> "拒绝理由必须带被拒成员的四要素: " + refused.refusal().detail());

        UmIr.Mod auditIr = refused.auditIr().orElseThrow();
        assertTrue(
                auditIr.mixins().get(0).mixins().get(0).injectionTargets().stream()
                        .anyMatch(target -> target.strategy() == UmIr.InjectionStrategy.ACCESSOR
                                && target.member().equals("getName()Ljava/lang/String;")),
                () -> "@Accessor 的既有映射必须在审计中间表示里保留: " + auditIr.mixins());
    }

    /**
     * 无描述符选择器照旧在转换阶段被拦下：它进不了注入清单（绝不按名字猜注入点），
     * 生产入口给的是 {@code UNMAPPED_DECLARATIONS}。
     */
    @Test
    void descriptorlessSelectorStaysUnmappedAndRefusesAtConvert(@TempDir Path directory) throws IOException {
        MemberAnnotations.Enrichment enrichment =
                MemberAnnotations.enrich("FABRIC", MIXIN_CLASS, MIXIN_ENTRY, mixinWithDescriptorlessSelector());

        assertTrue(
                enrichment.declared().unmappable().stream()
                        .anyMatch(item -> item.declaration().equals("injection-selector-without-descriptor")),
                () -> "无描述符选择器必须仍记为未映射: " + enrichment.declared().unmappable());
        assertTrue(
                enrichment.declared().injections().stream().noneMatch(injection -> injection.targetMember().equals("tick")),
                () -> "裸方法名不得进入注入清单: " + enrichment.declared().injections());

        FabricConverter.Outcome outcome = new FabricConverter().convert(modJar(directory, mixinWithDescriptorlessSelector()));
        FabricConverter.Outcome.Refused refused =
                assertInstanceOf(FabricConverter.Outcome.Refused.class, outcome, () -> "无描述符选择器必须整件拒绝: " + outcome);
        assertEquals("UNMAPPED_DECLARATIONS", refused.refusal().code());
    }

    @Test
    void unknownMemberAnnotationStaysUnmapped(@TempDir Path directory) throws IOException {
        MemberAnnotations.Enrichment enrichment =
                MemberAnnotations.enrich("FABRIC", MIXIN_CLASS, MIXIN_ENTRY, mixinWithUnknownMemberAnnotation());

        List<MixinClassReader.Unmapped> residual = enrichment.declared().unmappable();
        assertTrue(
                residual.stream().anyMatch(item -> item.declaration().equals("Deprecated")),
                () -> "不认识的成员注解必须仍记成未映射: " + residual);
        assertEquals(2, residual.size(), () -> "未映射条目不得被记载层吞掉: " + residual);

        FabricConverter.Outcome outcome = new FabricConverter().convert(modJar(directory, mixinWithUnknownMemberAnnotation()));
        FabricConverter.Outcome.Refused refused =
                assertInstanceOf(FabricConverter.Outcome.Refused.class, outcome, () -> "未知成员注解必须整件拒绝: " + outcome);
        assertEquals("UNMAPPED_DECLARATIONS", refused.refusal().code());
    }

    // ------------------------------------------------------------------ 夹具

    private static Path modJar(Path directory, byte[] mixinBytes) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(
                "fabric.mod.json",
                """
                {
                  "schemaVersion": 1,
                  "id": "membermod",
                  "version": "1.0.0",
                  "mixins": ["membermod.mixins.json"]
                }
                """.getBytes(StandardCharsets.UTF_8));
        entries.put(
                "membermod.mixins.json",
                """
                {
                  "package": "com.example.mixin",
                  "mixins": ["MemberMixin"]
                }
                """.getBytes(StandardCharsets.UTF_8));
        entries.put(MIXIN_ENTRY, mixinBytes);
        return ModJarBuilder.write(directory.resolve("mods"), "membermod-1.0.0.jar", entries);
    }

    /** 六个成员级注解各来一份，外加一条显式描述符的 @Inject（对照组）。 */
    private static byte[] memberAnnotationMixin() {
        ClassWriter writer = newWriter();
        declareMixinTarget(writer);

        field(writer, "name", "Ljava/lang/String;", SHADOW);
        field(writer, "count", "I", SHADOW, FINAL);
        field(writer, "flag", "Z", UNIQUE);
        field(writer, "cache", "Ljava/util/Map;", SHADOW, MUTABLE);
        methodWithValue(writer, "getName", "()Ljava/lang/String;", ACCESSOR, "name");
        methodWithValue(writer, "callTick", "()V", INVOKER, "tick");
        method(writer, "tickHook", "()V", SHADOW);
        methodWithElement(writer, "onUpdate", "()V", INJECT, "method", "tick()V");

        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] mixinWithDescriptorlessSelector() {
        ClassWriter writer = newWriter();
        declareMixinTarget(writer);
        field(writer, "flag", "Z", UNIQUE);
        methodWithElement(writer, "onUpdate", "()V", INJECT, "method", "tick");
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] mixinWithUnknownMemberAnnotation() {
        ClassWriter writer = newWriter();
        declareMixinTarget(writer);
        field(writer, "flag", "Z", UNIQUE);
        field(writer, "legacy", "I", "Ljava/lang/Deprecated;");
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void declareMixinTarget(ClassWriter writer) {
        AnnotationVisitor mixin = writer.visitAnnotation(MIXIN, true);
        AnnotationVisitor targets = mixin.visitArray("targets");
        targets.visit(null, "net.minecraft.client.MinecraftClient");
        targets.visitEnd();
        mixin.visitEnd();
    }

    private static ClassWriter newWriter() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, MIXIN_CLASS.replace('.', '/'), null, "java/lang/Object", null);
        return writer;
    }

    private static void field(ClassWriter writer, String name, String descriptor, String... annotations) {
        FieldVisitor field = writer.visitField(Opcodes.ACC_PRIVATE, name, descriptor, null, null);
        for (String annotation : annotations) {
            field.visitAnnotation(annotation, true).visitEnd();
        }
        field.visitEnd();
    }

    private static void method(ClassWriter writer, String name, String descriptor, String annotation) {
        MethodVisitor visitor = writer.visitMethod(Opcodes.ACC_PUBLIC, name, descriptor, null, null);
        visitor.visitAnnotation(annotation, true).visitEnd();
        visitor.visitCode();
        visitor.visitInsn(Opcodes.RETURN);
        visitor.visitMaxs(0, 0);
        visitor.visitEnd();
    }

    private static void methodWithValue(
            ClassWriter writer, String name, String descriptor, String annotation, String value) {
        methodWithElement(writer, name, descriptor, annotation, "value", value);
    }

    private static void methodWithElement(
            ClassWriter writer,
            String name,
            String descriptor,
            String annotation,
            String element,
            String value) {
        MethodVisitor visitor = writer.visitMethod(Opcodes.ACC_PUBLIC, name, descriptor, null, null);
        AnnotationVisitor annotationVisitor = visitor.visitAnnotation(annotation, true);
        annotationVisitor.visit(element, value);
        annotationVisitor.visitEnd();
        visitor.visitCode();
        visitor.visitInsn(Opcodes.RETURN);
        visitor.visitMaxs(0, 0);
        visitor.visitEnd();
    }
}
