package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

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
 * 注入目标的类名只有一条归位路：refmap 类级条目 → 索引侧的命名空间投影 → 原样。
 *
 * <h2>为什么这里要三条用例</h2>
 *
 * <p>同一条注入的落点有两条路写类名：注解的 {@code targets}、以及选择器里的 {@code Lowner;}。
 * 只给前者贴映射时，后者原样进 IR，预检按 {@code net.minecraft.*} + 非 intermediary 判成
 * {@code MIXIN_TARGET_NAME_NOT_PROJECTED}——那是我们只做了一半，不是模组写错。
 *
 * <p>三条用例的唯一变量分别是「refmap 里有没有这一条类级映射」与「这个名字在索引侧的表里有没有」：
 * 有 refmap 条目 → 用制品自己那一版；没有但表里有 → 用表；两处都没有 → 原样保留，由预检按缺口报。
 */
class QualifiedSelectorTargetMappingTest {

    private static final String MIXIN_CLASS = "com.example.mixin.OwnerQualifiedMixin";
    private static final String YARN_TARGET = "net.minecraft.world.entity.Entity";
    private static final String INTERMEDIARY_TARGET = "net.minecraft.class_1297";
    private static final String OWN_TARGET = "com.example.OwnOnlyTarget";
    private static final String QUALIFIED_SELECTOR = "L" + YARN_TARGET.replace('.', '/') + ";tick()V";

    /** 选择器自带 owner 的那个形态：owner 与 @Mixin(targets=) 是同一个名字。 */
    private static final String OWN_QUALIFIED_SELECTOR = "L" + OWN_TARGET.replace('.', '/') + ";tick()V";

    @Test
    void refmapClassEntryAppliesToTheSelectorOwnerToo(@TempDir Path directory) throws Exception {
        List<UmIr.InjectionTarget> targets =
                targets(directory, refmapWithClassEntry(), YARN_TARGET, QUALIFIED_SELECTOR, "refmap");

        assertEquals(1, targets.size(), "一条 @Inject 必须产出一条注入目标，实际: " + targets);
        assertEquals(
                INTERMEDIARY_TARGET,
                targets.get(0).targetClass(),
                "选择器里的 owner 与 @Mixin(targets=) 必须走同一条 refmap 类级映射");
    }

    @Test
    void shippedNamespaceTableCatchesWhatTheRefmapDidNot(@TempDir Path directory) throws Exception {
        List<UmIr.InjectionTarget> targets =
                targets(directory, refmapWithoutClassEntry(), YARN_TARGET, QUALIFIED_SELECTOR, "no-refmap-entry");

        assertEquals(1, targets.size(), "一条 @Inject 必须产出一条注入目标，实际: " + targets);
        assertEquals(
                INTERMEDIARY_TARGET,
                targets.get(0).targetClass(),
                "refmap 没有这一条时由索引侧的命名空间投影接手（官方名 → intermediary），"
                        + "不再是「原样进 IR、由预检报 MIXIN_TARGET_NAME_NOT_PROJECTED」");
    }

    @Test
    void nameThatNobodyKnowsStaysAsWritten(@TempDir Path directory) throws Exception {
        List<UmIr.InjectionTarget> targets =
                targets(directory, refmapWithoutClassEntry(), OWN_TARGET, OWN_QUALIFIED_SELECTOR, "unknown-target");

        assertEquals(1, targets.size(), "一条 @Inject 必须产出一条注入目标，实际: " + targets);
        assertEquals(
                OWN_TARGET,
                targets.get(0).targetClass(),
                "refmap 与索引表都没有这个名字时必须原样保留：转换层不许猜一个类名出来");
        assertEquals("tick()V", targets.get(0).member(), "成员名同样不许被这条用例改动");
    }

    @Test
    void srgMemberLookupUsesTheNameBeforeProjection() {
        RefMap empty = RefMap.empty();
        TargetProjection absent = TargetProjection.absent(
                dev.unimute.preflight.host.MappingProfile.minecraft1201());

        assertEquals(
                YARN_TARGET,
                TargetClassMapping.beforeProjection(empty, MIXIN_CLASS, YARN_TARGET),
                "查 SRG 成员表要用投影前的那一份（官方名），表就是按官方名索引的");
        assertEquals(
                INTERMEDIARY_TARGET,
                TargetClassMapping.toRuntime(empty, absent, MIXIN_CLASS, YARN_TARGET),
                "而落点用的是投影后的运行期名——两者不是同一个名字，不许混用");
    }

    private static List<UmIr.InjectionTarget> targets(
            Path directory, byte[] refmap, String target, String selector, String variant) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", descriptor());
        entries.put("neomod.mixins.json", mixinConfig());
        entries.put("neomod.refmap.json", refmap);
        entries.put(MIXIN_CLASS.replace('.', '/') + ".class", mixinClass(target, selector));
        entries.put("com/example/Mod.class", entrypointClass());
        Path jar = ModJarBuilder.write(directory, "artifact-" + variant + ".jar", entries);
        FabricConverter.Outcome.Converted converted = assertInstanceOf(
                FabricConverter.Outcome.Converted.class, new FabricConverter().convert(SourceJar.open(jar)));
        return converted.ir().mixins().get(0).mixins().get(0).injectionTargets();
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

    /** 类级条目：官方名 → intermediary。选择器里的 owner 就是这一条。 */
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

    /** 同一张表，但这一条成员的类级条目不在（只有另一条方法有成员映射）：类名交给索引侧的表。 */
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

    private static byte[] mixinClass(String target, String selector) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, MIXIN_CLASS.replace('.', '/'), null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixin.visitArray("targets");
        targets.visit(null, target);
        targets.visitEnd();
        mixin.visitEnd();
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, "onTick", "()V", null, null);
        AnnotationVisitor inject = method.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        AnnotationVisitor selectors = inject.visitArray("method");
        selectors.visit(null, selector);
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
