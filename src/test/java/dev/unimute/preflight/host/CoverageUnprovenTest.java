package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 成员查不到时的两种结局必须分开：<b>确实不存在</b>（{@code MIXIN_TARGET_MEMBER_UNRESOLVED}）与
 * <b>我们没索引到它</b>（{@code MIXIN_TARGET_COVERAGE_UNPROVEN}）。
 *
 * <p>合成一个值的后果是那句最贵的错：把我们的视野缺口写成「模组的目标不存在」，玩家会以为是模组坏了。
 * 这里的判据是我们自己的数据能不能自证成员表被采过——
 *
 * <ol>
 *   <li>具体类在索引里零方法：class 文件里每个具体类至少有 {@code <init>}，零方法只可能是没读到；</li>
 *   <li>整份索引没有任何类声明字段：字段表整批没采到，此时「这个字段不存在」没有依据。</li>
 * </ol>
 *
 * <p>三条用例的唯一变量是这两个判据本身，健康索引那一条用来证明闸门没有把正常的否定一并吞掉。
 */
class CoverageUnprovenTest {

    private static final String ENTITY = "net/minecraft/Entity";

    @Test
    void concreteClassWithNoMethodTableCannotProveAMemberIsAbsent(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(classWith(
                directory, ENTITY, "java/lang/Object", new String[0], new String[] {"health:I"}));

        JarInjectionTargetRegistry.Resolution.Unresolved unresolved =
                assertInstanceOf(JarInjectionTargetRegistry.Resolution.Unresolved.class, registry.resolve(ENTITY, "jump()V"));

        assertEquals("MIXIN_TARGET_COVERAGE_UNPROVEN", unresolved.refusal().code(), "零方法表不构成「确实不存在」的证据");
        String detail = unresolved.refusal().detail();
        assertTrue(detail.contains("覆盖 "), "detail 必须写出索引覆盖了多少类: " + detail);
        assertTrue(
                detail.contains("net.minecraft.Entity#jump()V"),
                "detail 必须写出被查的名字（索引里的点号写法）: " + detail);
        assertTrue(detail.contains("没读到它的成员表"), "detail 必须写出为什么无法区分「不存在」与「没索引」: " + detail);
    }

    @Test
    void fieldTargetOnAnIndexWithoutAnyFieldTableIsCoverageUnproven(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry =
                registry(classWith(directory, ENTITY, "java/lang/Object", new String[] {"tick:()V"}, new String[0]));

        JarInjectionTargetRegistry.Resolution.Unresolved unresolved =
                assertInstanceOf(JarInjectionTargetRegistry.Resolution.Unresolved.class, registry.resolve(ENTITY, "missing:I"));

        assertEquals("MIXIN_TARGET_COVERAGE_UNPROVEN", unresolved.refusal().code(), "字段表整批没采到时不许断言字段不存在");
        assertTrue(
                unresolved.refusal().detail().contains("字段表整批没采到"),
                "detail 必须点出缺的是哪一列: " + unresolved.refusal().detail());
    }

    @Test
    void healthyIndexStillReportsTheMemberAsGenuinelyAbsent(@TempDir Path directory) throws IOException {        JarInjectionTargetRegistry registry = registry(classWith(
                directory, ENTITY, "java/lang/Object", new String[] {"tick:()V"}, new String[] {"health:I"}));

        JarInjectionTargetRegistry.Resolution.Unresolved method =
                assertInstanceOf(JarInjectionTargetRegistry.Resolution.Unresolved.class, registry.resolve(ENTITY, "jump()V"));
        assertEquals("MIXIN_TARGET_MEMBER_UNRESOLVED", method.refusal().code(), "方法表与字段表都可核对时，否定是有证据的");

        JarInjectionTargetRegistry.Resolution.Unresolved field =
                assertInstanceOf(JarInjectionTargetRegistry.Resolution.Unresolved.class, registry.resolve(ENTITY, "missing:I"));
        assertEquals("MIXIN_TARGET_MEMBER_UNRESOLVED", field.refusal().code(), "索引里有字段表，字段否定同样成立");
    }

    /**
     * 投影缺席且两边不是同一套拼写时，一条制品级缺口说清「N 个目标无从判定」，而不是 N 条。
     *
     * <p>判据只能是拼写风格：同一种风格（这里第三条用例）字面比对就是完整判据，不需要投影；
     * 不同风格又没有换名表时，换不过去也不许声称不存在——但也不许逐条升成拒绝。
     */
    @Test
    void missingProjectionIsReportedOncePerArtifactNotPerTarget(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(classWith(
                directory,
                ENTITY,
                "java/lang/Object",
                new String[] {"method_8444:()V", "field_2000:I"},
                new String[0]));

        JarInjectionTargetRegistry.Resolution.Unresolved first =
                assertInstanceOf(JarInjectionTargetRegistry.Resolution.Unresolved.class, registry.resolve(ENTITY, "tick()V"));
        assertEquals("MIXIN_TARGET_COVERAGE_UNPROVEN", first.refusal().code(), "换不过名字时不许记成模组缺陷");
        assertInstanceOf(JarInjectionTargetRegistry.Resolution.Unresolved.class, registry.resolve(ENTITY, "health:I"));

        assertEquals(2, registry.unjudgedMemberCount(), "两条目标各记一次，但只在制品级那条里报数");

        java.util.Optional<dev.unimute.failure.LoadRefusal> artifact = registry.unresolvedProjectionRefusal("probe.jar");
        assertTrue(artifact.isPresent(), "有无从判定的目标时，制品级缺口必须存在");
        String detail = artifact.get().detail();
        assertEquals("MIXIN_TARGET_COVERAGE_UNPROVEN", artifact.get().code());
        assertEquals("probe.jar", artifact.get().subject());
        assertTrue(detail.contains("2 个成员目标无从判定"), "detail 必须报出代价的规模: " + detail);
        assertTrue(detail.contains("不是它们不存在"), "detail 必须说清这不是目标的缺失: " + detail);
    }

    @Test
    void withoutProjectionButSameSpellingTheVerdictStaysAPlainAbsence(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(classWith(
                directory, ENTITY, "java/lang/Object", new String[] {"tick:()V"}, new String[] {"health:I"}));

        JarInjectionTargetRegistry.Resolution.Unresolved unresolved =
                assertInstanceOf(JarInjectionTargetRegistry.Resolution.Unresolved.class, registry.resolve(ENTITY, "jump()V"));

        assertEquals("MIXIN_TARGET_MEMBER_UNRESOLVED", unresolved.refusal().code(), "两边同一套拼写时字面比对就是完整判据");
        assertEquals(0, registry.unjudgedMemberCount(), "没有无从判定的目标，制品级缺口必须不出现");
        assertTrue(registry.unresolvedProjectionRefusal("probe.jar").isEmpty(), "空的时候不许编一条缺口出来");
    }

    private static JarInjectionTargetRegistry registry(Path classes) throws IOException {
        return new JarInjectionTargetRegistry(HostClassIndex.ofClassesDirectory(classes));
    }

    private static Path classWith(
            Path directory, String name, String superName, String[] methods, String[] fields) throws IOException {
        Path classes = directory.resolve("classes");
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, name, null, superName, null);
        for (String method : methods) {
            int separator = method.indexOf(':');
            MethodVisitor visitor = writer.visitMethod(
                    Opcodes.ACC_PUBLIC, method.substring(0, separator), method.substring(separator + 1), null, null);
            visitor.visitCode();
            visitor.visitInsn(Opcodes.RETURN);
            visitor.visitMaxs(0, 1);
            visitor.visitEnd();
        }
        for (String field : fields) {
            int separator = field.indexOf(':');
            FieldVisitor visitor = writer.visitField(
                    Opcodes.ACC_PUBLIC, field.substring(0, separator), field.substring(separator + 1), null, null);
            visitor.visitEnd();
        }
        writer.visitEnd();
        Path file = classes.resolve(name + ".class");
        Files.createDirectories(file.getParent());
        Files.write(file, writer.toByteArray());
        return classes;
    }
}
