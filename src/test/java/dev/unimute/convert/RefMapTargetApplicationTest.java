package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.ModJarBuilder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * refmap 的裸类名映射必须真的落到注入目标上：{@code @Mixin(targets=)} 与配置里写的 yarn 名
 * 要换成 intermediary 名，否则宿主索引按 intermediary 建，永远解析不到。
 *
 * <p>这是端到端（转换层）的证明：制品 → fabric.mod.json → mixin 配置 → 混合类 → refmap → IR。
 * 整合树上的 `RealHostIndexTest#realHostIndexClearsClassUnresolvedForRealArtifacts` 用的是真
 * lithium 制品与真宿主索引，那一栏由主在整合树上量；本用例锁的是「我们这边有没有把映射贴上去」。
 */
class RefMapTargetApplicationTest {

    private static final String MIXIN_CLASS = "com.example.mixin.ComposterMixin";
    private static final String YARN_TARGET = "net.minecraft.block.ComposterBlock";
    private static final String INTERMEDIARY_TARGET = "net.minecraft.class_3962";

    @Test
    void mixinTargetsAnnotationIsRewrittenThroughTheRefmapClassMapping(@TempDir Path directory) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", descriptor());
        entries.put("neomod.mixins.json", mixinConfig());
        entries.put("neomod.refmap.json", refmap());
        entries.put(MIXIN_CLASS.replace('.', '/') + ".class", mixinClass());
        entries.put("com/example/Mod.class", entrypointClass());
        Path jar = ModJarBuilder.write(directory, "artifact.jar", entries);

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(SourceJar.open(jar)));

        List<UmIr.MixinClass> mixins = converted.ir().mixins().get(0).mixins();
        assertEquals(1, mixins.size());
        List<String> targets = mixins.get(0).injectionTargets().stream()
                .map(UmIr.InjectionTarget::targetClass)
                .distinct()
                .toList();
        assertTrue(
                targets.contains(INTERMEDIARY_TARGET),
                () -> "refmap 的裸类名映射必须贴到注入目标上，实际: " + targets);
        assertTrue(
                targets.stream().noneMatch(YARN_TARGET::equals),
                () -> "映射之后不许再留下 yarn 名，实际: " + targets);
    }

    @Test
    void unmappedTargetIsLeftAsWrittenInsteadOfGuessed(@TempDir Path directory) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", descriptor());
        // 不声明 refmap：目标必须原样进 IR，由预检按缺口报。
        entries.put("neomod.mixins.json", mixinConfigWithoutRefmap());
        entries.put(MIXIN_CLASS.replace('.', '/') + ".class", mixinClass());
        entries.put("com/example/Mod.class", entrypointClass());
        Path jar = ModJarBuilder.write(directory, "artifact.jar", entries);

        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(SourceJar.open(jar)));

        List<String> targets = converted.ir().mixins().get(0).mixins().get(0).injectionTargets().stream()
                .map(UmIr.InjectionTarget::targetClass)
                .distinct()
                .toList();
        assertTrue(
                targets.contains(YARN_TARGET),
                () -> "没有 refmap 时目标必须原样进 IR（由预检按缺口报），不许猜一个名字: " + targets);
    }

    /** 入口点类必须真的在制品里，否则转换层会以「声明的入口点类不在制品中」拒绝。 */
    private static byte[] entrypointClass() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V17,
                Opcodes.ACC_PUBLIC,
                "com/example/Mod",
                null,
                "java/lang/Object",
                new String[] {"net/fabricmc/api/ModInitializer"});
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] descriptor() {
        return """
                {
                  "schemaVersion": 1,
                  "id": "neomod",
                  "version": "1.0.0",
                  "entrypoints": { "main": ["com.example.Mod"] },
                  "mixins": ["neomod.mixins.json"]
                }
                """
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] mixinConfig() {
        return """
                {
                  "required": true,
                  "package": "com.example.mixin",
                  "compatibilityLevel": "JAVA_17",
                  "refmap": "neomod.refmap.json",
                  "mixins": ["ComposterMixin"]
                }
                """
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] mixinConfigWithoutRefmap() {
        return """
                {
                  "required": true,
                  "package": "com.example.mixin",
                  "compatibilityLevel": "JAVA_17",
                  "mixins": ["ComposterMixin"]
                }
                """
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] refmap() {
        return """
                {
                  "mappings": {
                    "com/example/mixin/ComposterMixin": {
                      "net.minecraft.block.ComposterBlock": "net/minecraft/class_3962"
                    }
                  },
                  "data": { "named:intermediary": {} }
                }
                """
                .getBytes(StandardCharsets.UTF_8);
    }

    /** 一个带 {@code @Mixin(targets="net.minecraft.block.ComposterBlock")} 与一个 {@code @Inject} 的混合类。 */
    private static byte[] mixinClass() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, MIXIN_CLASS.replace('.', '/'), null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixin.visitArray("targets");
        targets.visit(null, YARN_TARGET);
        targets.visitEnd();
        mixin.visitEnd();
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, "onCompost", "()V", null, null);
        AnnotationVisitor inject = method.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        AnnotationVisitor at = inject.visitArray("method");
        at.visit(null, "maybeLoad*");
        at.visitEnd();
        inject.visitEnd();
        method.visitCode();
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
