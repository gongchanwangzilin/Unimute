package dev.unimute.convert.member;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.convert.FabricConverter;
import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 「承载过的声明不进未映射清单」这条排除的两向判据：一条证明影子/常量成员的事实已经在
 * {@code MixinClass.shadowMembers} / {@code finalMembers} 里时，同一件事不再被记成我们的债；
 * 一条证明没有槽位承载的成员声明仍然进 {@code unmappable} 并带已登记的码。
 *
 * <p>只做前一条的判据是从没触发过的那个方向：整条通道一关，{@code @Unique} 这类真正没承载的声明
 * 就会被静默吞掉，症状是转换通过、缺口为零，而模组的语义一处都没落地。
 */
class MemberAnnotationsCarriedDeclarationTest {

    private static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String SHADOW = "Lorg/spongepowered/asm/mixin/Shadow;";
    private static final String UNIQUE = "Lorg/spongepowered/asm/mixin/Unique;";
    private static final String FINAL = "Lorg/spongepowered/asm/mixin/Final;";
    private static final String MUTABLE = "Lorg/spongepowered/asm/mixin/Mutable;";
    private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";

    private static final String MIXIN_CLASS = "com.example.mixin.CarriedMixin";
    private static final String MIXIN_ENTRY = "com/example/mixin/CarriedMixin.class";

    @Test
    void carriedMemberDeclarationsStayOutOfTheUnmappedLedgerAndTheArtifactConverts(@TempDir Path directory)
            throws IOException {
        byte[] bytes = carriedMemberMixin();

        MemberAnnotations.Enrichment enrichment =
                MemberAnnotations.enrich("FABRIC", MIXIN_CLASS, MIXIN_ENTRY, bytes);
        assertTrue(
                enrichment.declared().unmappable().isEmpty(),
                () -> "已被 shadowMembers / finalMembers 承载的成员声明不许再记一次未映射: "
                        + enrichment.declared().unmappable());
        assertEquals(
                List.of("cache:Ljava/util/Map;", "count:I", "name:Ljava/lang/String;", "tickHook()V"),
                enrichment.shadowMembers(),
                "影子成员事实必须落在 IR 槽位上");
        assertEquals(List.of("count:I"), enrichment.finalMembers(), "final 成员事实必须落在 IR 槽位上");

        FabricConverter.Outcome outcome = new FabricConverter().convert(modJar(directory, bytes));
        assertInstanceOf(
                FabricConverter.Outcome.Converted.class,
                outcome,
                () -> "承载过的声明不该把正常制品判死: " + outcome);
    }

    @Test
    void memberDeclarationWithoutACarrierStaysUnmappedAndStillGetsACode(@TempDir Path directory) throws IOException {
        byte[] bytes = uniqueMemberMixin();

        MemberAnnotations.Enrichment enrichment =
                MemberAnnotations.enrich("FABRIC", MIXIN_CLASS, MIXIN_ENTRY, bytes);
        List<String> declarations = enrichment.declared().unmappable().stream()
                .map(dev.unimute.convert.MixinClassReader.Unmapped::declaration)
                .toList();
        assertTrue(
                declarations.contains("Unique"),
                () -> "没有槽位承载的成员声明必须仍然进未映射清单，不许被这条排除吞掉: " + declarations);
        assertTrue(enrichment.shadowMembers().isEmpty(), "成员级 @Unique 不产生影子成员事实");

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class,
                new FabricConverter().convert(modJar(directory, bytes)),
                "没承载的声明记缺口继续加载，不整件拒绝");
        assertTrue(
                converted.gaps().stream()
                        .allMatch(gap -> CapabilityGapCodes.isCapabilityGap(gap.code())),
                () -> "缺口行的码必须已登记，否则报表按码聚合时会落进「其它」: " + converted.gaps());
        assertTrue(
                converted.gaps().stream().anyMatch(gap -> gap.reason().contains("flag")),
                () -> "缺口行必须点名是哪个成员，读者才复核得了: " + converted.gaps());
    }

    // ------------------------------------------------------------------ 夹具

    /** {@code @Shadow}/{@code @Final}/{@code @Mutable} 全部有 IR 槽位，另加一条带描述符的 {@code @Inject}。 */
    private static byte[] carriedMemberMixin() {
        ClassWriter writer = newWriter();
        declareMixinTarget(writer);
        field(writer, "name", "Ljava/lang/String;", SHADOW);
        field(writer, "count", "I", SHADOW, FINAL);
        field(writer, "cache", "Ljava/util/Map;", SHADOW, MUTABLE);
        method(writer, "tickHook", "()V", SHADOW);
        methodWithElement(writer, "onUpdate", "()V", INJECT, "method", "tick()V");
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 成员级 {@code @Unique} 没有槽位承载：它必须留在未映射清单里，并带已登记的码进缺口。 */
    private static byte[] uniqueMemberMixin() {
        ClassWriter writer = newWriter();
        declareMixinTarget(writer);
        field(writer, "flag", "Z", UNIQUE);
        methodWithElement(writer, "onUpdate", "()V", INJECT, "method", "tick()V");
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

    private static void methodWithElement(
            ClassWriter writer, String name, String descriptor, String annotation, String element, String value) {
        MethodVisitor visitor = writer.visitMethod(Opcodes.ACC_PUBLIC, name, descriptor, null, null);
        AnnotationVisitor annotationVisitor = visitor.visitAnnotation(annotation, true);
        annotationVisitor.visit(element, value);
        annotationVisitor.visitEnd();
        visitor.visitCode();
        visitor.visitInsn(Opcodes.RETURN);
        visitor.visitMaxs(0, 0);
        visitor.visitEnd();
    }

    private static Path modJar(Path directory, byte[] mixinBytes) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(
                "fabric.mod.json",
                """
                {
                  "schemaVersion": 1,
                  "id": "carriedmod",
                  "version": "1.0.0",
                  "mixins": ["carriedmod.mixins.json"]
                }
                """.getBytes(StandardCharsets.UTF_8));
        entries.put(
                "carriedmod.mixins.json",
                """
                {
                  "package": "com.example.mixin",
                  "mixins": ["CarriedMixin"]
                }
                """.getBytes(StandardCharsets.UTF_8));
        entries.put(MIXIN_ENTRY, mixinBytes);
        return ModJarBuilder.write(directory.resolve("mods"), "carriedmod-1.0.0.jar", entries);
    }
}
