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
 * 选择器里自带的声明类（{@code Lowner;member(...)} 的 {@code owner}）必须和 {@code @Mixin(targets=…)}
 * 走<b>同一条</b>投影顺序：先制品自己的 refmap 类级条目，再投影表；两层都落空就保持原文。
 *
 * <h2>为什么这也是 refmap 的账</h2>
 *
 * <p>同一条注入的落点有两条路写类名：注解的 {@code targets}、以及选择器里的 {@code Lowner;}。
 * 只给前者贴映射时，后者原样进 IR，预检按 {@code net.minecraft.*} + 非 intermediary 判成
 * {@code MIXIN_TARGET_NAME_NOT_PROJECTED}——那是我们只做了一半，不是模组写错。
 *
 * <p>两条用例，唯一变量是「refmap 里有没有这一条类级映射」：
 * 有 → 目标类换成 intermediary；没有 → 原样保留，由预检按缺口报（转换层不许猜）。
 */
class QualifiedSelectorTargetMappingTest {

    private static final String MIXIN_CLASS = "com.example.mixin.OwnerQualifiedMixin";
    private static final String YARN_TARGET = "net.minecraft.world.entity.Entity";
    private static final String INTERMEDIARY_TARGET = "net.minecraft.class_1297";
    private static final String QUALIFIED_SELECTOR = "L" + YARN_TARGET.replace('.', '/') + ";tick()V";

    @Test
    void qualifiedOwnerIsMappedThroughTheRefmapClassEntry(@TempDir Path directory) throws Exception {
        FabricConverter.Outcome.Converted converted = convert(directory, refmapWithClassEntry(), "refmap");

        List<UmIr.InjectionTarget> targets = converted.ir().mixins().get(0).mixins().get(0).injectionTargets();
        assertEquals(1, targets.size(), "一条 @Inject 必须产出一条注入目标，实际: " + targets);
        assertEquals(
                INTERMEDIARY_TARGET,
                targets.get(0).targetClass(),
                () -> "选择器里的 owner 必须和 targets 走同一条 refmap 类级映射，实际: " + targets.get(0).targetClass());
    }

    @Test
    void qualifiedOwnerWithoutMappingsStaysAsWrittenSoPreflightCanReportIt(@TempDir Path directory) throws Exception {
        FabricConverter.Outcome.Converted converted = convert(directory, refmapWithoutClassEntry(), "no-refmap-entry");

        List<UmIr.InjectionTarget> targets = converted.ir().mixins().get(0).mixins().get(0).injectionTargets();
        assertEquals(1, targets.size(), "一条 @Inject 必须产出一条注入目标，实际: " + targets);
        assertEquals(
                YARN_TARGET,
                targets.get(0).targetClass(),
                "没有任何映射时目标类必须原样进 IR（由预检按缺口报），不许在这里猜一个名字");
        assertTrue(
                targets.get(0).member().endsWith("tick()V"),
                () -> "成员名必须原样保留，实际: " + targets.get(0).member());
    }

    private static FabricConverter.Outcome.Converted convert(Path directory, byte[] refmap, String variant)
            throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", descriptor());
        entries.put("neomod.mixins.json", mixinConfig());
        entries.put("neomod.refmap.json", refmap);
        entries.put(MIXIN_CLASS.replace('.', '/') + ".class", mixinClass());
        entries.put("com/example/Mod.class", entrypointClass());
        Path jar = ModJarBuilder.write(directory, "artifact-" + variant + ".jar", entries);
        return assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(SourceJar.open(jar)));
    }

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
                  "mixins": ["OwnerQualifiedMixin"]
                }
                """
                .getBytes(StandardCharsets.UTF_8);
    }

    /** 类级条目：yarn 类名 → intermediary。选择器里的 owner 就是这一条。 */
    private static byte[] refmapWithClassEntry() {
        return """
                {
                  "mappings": {
                    "com/example/mixin/OwnerQualifiedMixin": {
                      "%s": "net/minecraft/class_1297"
                    }
                  }
                }
                """
                .formatted(YARN_TARGET)
                .getBytes(StandardCharsets.UTF_8);
    }

    /**
     * 同一张表，但这一条成员的类级条目不在（只有另一条方法有成员映射）：owner 必须原样保留。
     *
     * <p>唯一变量就是「class 级条目在不在」，所以这里不写 {@code tick} 的成员条目——写了它会改成员名，
     * 那条差异会混进这条用例想证明的那一件事里。
     */
    private static byte[] refmapWithoutClassEntry() {
        return """
                {
                  "mappings": {
                    "com/example/mixin/OwnerQualifiedMixin": {
                      "other()V": "Lnet/minecraft/class_1297;method_1()V"
                    }
                  }
                }
                """
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] mixinClass() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, MIXIN_CLASS.replace('.', '/'), null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixin.visitArray("targets");
        targets.visit(null, YARN_TARGET);
        targets.visitEnd();
        mixin.visitEnd();
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, "onTick", "()V", null, null);
        AnnotationVisitor inject = method.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        AnnotationVisitor selectors = inject.visitArray("method");
        selectors.visit(null, QUALIFIED_SELECTOR);
        selectors.visitEnd();
        inject.visitEnd();
        method.visitCode();
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
