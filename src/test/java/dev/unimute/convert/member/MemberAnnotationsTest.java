package dev.unimute.convert.member;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.convert.FabricConverter;
import dev.unimute.convert.MixinClassReader;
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
 * 成员级注解承载的最小用例：正例证明六个注解被识别成四要素记载且不再阻断转换；
 * 反例分两栏——包外注解（{@code @Deprecated}）留痕不拒绝，Mixin 家族里 v1 没实现的
 * 成员注解仍按 CLS-006 拒绝（承载不等于放宽白名单）。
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
    private static final String WRAP_OPERATION =
            "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;";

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
        assertTrue(!finalOnCount.onMethod(), "字段描述符不该被判成方法");

        MemberAnnotations.MemberAnnotation shadowMethod = enrichment.members().stream()
                .filter(member -> member.kind() == MemberAnnotations.Kind.SHADOW && member.onMethod())
                .findFirst()
                .orElseThrow(() -> new AssertionError("方法级 @Shadow 必须被单独记载: " + enrichment.members()));
        assertEquals("tickHook()V", shadowMethod.member() + shadowMethod.descriptor());

        assertTrue(
                enrichment.declared().unmappable().isEmpty(),
                () -> "成员级注解被承载后不该再留在未映射清单里: " + enrichment.declared().unmappable());
    }

    @Test
    void carriesDescriptorlessSelectorsInsteadOfRefusingTheWholeArtifact() throws IOException {
        MemberAnnotations.Enrichment enrichment = MemberAnnotations.enrich(
                "FABRIC", MIXIN_CLASS, MIXIN_ENTRY, mixinWithDescriptorlessSelector());

        List<MemberAnnotations.CarriedSelector> carried = enrichment.carried();
        assertEquals(1, carried.size(), () -> "缺少描述符的选择器必须被承载: " + carried);
        assertEquals("tick", carried.get(0).selector(), "承载的选择器只保留方法名，绝不补描述符");
        assertEquals(UmIr.InjectionStrategy.INJECT, carried.get(0).strategy());
        assertEquals("onUpdate()V", carried.get(0).handler());

        assertTrue(
                enrichment.declared().unmappable().isEmpty(),
                () -> "无描述符选择器不该再产生未映射声明: " + enrichment.declared().unmappable());
        assertTrue(
                enrichment.declared().injections().stream().anyMatch(injection -> injection.targetMember().equals("tick")),
                () -> "承载的选择器必须进入注入清单，留给宿主阶段解析: " + enrichment.declared().injections());
    }

    @Test
    void foreignMemberAnnotationIsTracedButNeverRefused(@TempDir Path directory) throws IOException {
        byte[] bytes = mixinWithForeignMemberAnnotation();
        MemberAnnotations.Enrichment enrichment = MemberAnnotations.enrich("FABRIC", MIXIN_CLASS, MIXIN_ENTRY, bytes);

        assertTrue(
                enrichment.declared().unmappable().isEmpty(),
                () -> "包外成员注解不是模组对宿主的声明，不该产生未映射声明: "
                        + enrichment.declared().unmappable());
        assertEquals(
                List.of("Deprecated"),
                enrichment.declared().ignoredAnnotations().stream()
                        .map(MixinClassReader.IgnoredAnnotation::annotation)
                        .toList(),
                () -> "被忽略的成员注解必须留痕，重建时不许蒸发: " + enrichment.declared().ignoredAnnotations());

        FabricConverter.Outcome outcome = new FabricConverter().convert(modJar(directory, bytes));
        assertInstanceOf(
                FabricConverter.Outcome.Converted.class, outcome, () -> "@Deprecated 不许再造成整件拒绝: " + outcome);
    }

    @Test
    void unimplementedMixinMemberAnnotationStaysUnmapped(@TempDir Path directory) throws IOException {
        byte[] bytes = mixinWithUnimplementedMixinMemberAnnotation();
        MemberAnnotations.Enrichment enrichment = MemberAnnotations.enrich("FABRIC", MIXIN_CLASS, MIXIN_ENTRY, bytes);

        List<MixinClassReader.Unmapped> residual = enrichment.declared().unmappable();
        assertEquals(1, residual.size(), () -> "Mixin 家族里 v1 没实现的成员注解必须仍记成未映射: " + residual);
        assertEquals("WrapOperation", residual.get(0).declaration());

        FabricConverter.Outcome outcome = new FabricConverter().convert(modJar(directory, bytes));
        FabricConverter.Outcome.Refused refused = assertInstanceOf(
                FabricConverter.Outcome.Refused.class, outcome, () -> "未实现的 Mixin 家族成员注解必须整件拒绝: " + outcome);
        assertEquals("UNMAPPED_DECLARATIONS", refused.refusal().code());
    }

    @Test
    void memberAnnotatedArtifactConvertsThroughTheRealConverter(@TempDir Path directory) throws IOException {
        FabricConverter.Outcome outcome = new FabricConverter().convert(modJar(directory, memberAnnotationMixin()));

        FabricConverter.Outcome.Converted converted =
                assertInstanceOf(FabricConverter.Outcome.Converted.class, outcome, () -> "成员级注解必须不再阻断转换: " + outcome);
        UmIr.Mod ir = converted.ir();
        assertTrue(ir.unmappedDeclarations().isEmpty(), () -> "不该留下未映射声明: " + ir.unmappedDeclarations());
        assertTrue(
                ir.mixins().get(0).mixins().get(0).injectionTargets().stream()
                        .anyMatch(target -> target.strategy() == UmIr.InjectionStrategy.ACCESSOR),
                () -> "@Accessor 的既有映射必须保留: " + ir.mixins());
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

    /** 包外的成员注解：{@code @Deprecated} 只描述既有事实，不改变注入目标。 */
    private static byte[] mixinWithForeignMemberAnnotation() {
        ClassWriter writer = newWriter();
        declareMixinTarget(writer);
        field(writer, "flag", "Z", UNIQUE);
        field(writer, "legacy", "I", "Ljava/lang/Deprecated;");
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** Mixin 家族里 v1 没实现的成员注解：语义不明就必须拒绝，不许放行后运行期再看。 */
    private static byte[] mixinWithUnimplementedMixinMemberAnnotation() {
        ClassWriter writer = newWriter();
        declareMixinTarget(writer);
        field(writer, "flag", "Z", UNIQUE);
        method(writer, "wrapTick", "()V", WRAP_OPERATION);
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
