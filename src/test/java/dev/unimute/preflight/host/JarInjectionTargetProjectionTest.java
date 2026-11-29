package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import dev.unimute.preflight.InjectionTargetRegistry;
import dev.unimute.preflight.MixinPreflight;
import dev.unimute.testsupport.IrFixtures;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 投影必须落在生产链里，而不是只作为一个类存在。
 *
 * <p>这条用例同时钉住两件事：同一份宿主索引，<b>不带投影</b>时还原料（intermediary 写法）的目标照旧
 * 被拒绝；<b>带投影</b>时同一个目标经 {@link MixinPreflight#check} 通过，并带出 mojmap 坐标。
 * 只有两半都在，才能说明通过率的提升来自投影本身，而不是判据被放宽。
 */
class JarInjectionTargetProjectionTest {

    private static final String MOJMAP_CLASS = "net.minecraft.entity.Entity";
    private static final String INTERMEDIARY_CLASS = "net/minecraft/class_1";
    private static final String INTERMEDIARY_MEMBER = "method_1()V";
    private static final String MOJMAP_MEMBER = "tick()V";

    @Test
    void registryWithoutProjectionRefusesTheIntermediaryTarget(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);
        JarInjectionTargetRegistry registry = new JarInjectionTargetRegistry(fixture.index());

        assertFalse(registry.hasProjection(), "这份注册表不带投影");
        InjectionTargetRegistry.Resolution.Unresolved unresolved = assertInstanceOf(
                InjectionTargetRegistry.Resolution.Unresolved.class,
                registry.resolve(INTERMEDIARY_CLASS, INTERMEDIARY_MEMBER));
        assertEquals("MIXIN_TARGET_CLASS_UNRESOLVED", unresolved.refusal().code());
    }

    @Test
    void registryWithProjectionResolvesToMojmapCoordinates(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);
        JarInjectionTargetRegistry registry =
                new JarInjectionTargetRegistry(fixture.index(), fixture.projection());

        InjectionTargetRegistry.Resolution.Resolved resolved = assertInstanceOf(
                InjectionTargetRegistry.Resolution.Resolved.class,
                registry.resolve(INTERMEDIARY_CLASS, INTERMEDIARY_MEMBER));

        assertEquals(MOJMAP_CLASS, resolved.targetClass(), "解析结果必须给出宿主索引认得的 mojmap 类名");
        assertEquals(MOJMAP_MEMBER, resolved.member(), "解析结果必须给出 mojmap 成员名");
        assertEquals(MOJMAP_CLASS, resolved.declaredBy());
    }

    @Test
    void productionPreflightAcceptsWhatItRefusedWithoutTheProjection(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);
        UmIr.Mod mod = IrFixtures.mod(
                "renderprobe",
                List.of(IrFixtures.target(
                        INTERMEDIARY_CLASS, INTERMEDIARY_MEMBER, UmIr.InjectionStrategy.INJECT)));

        MixinPreflight.Result without =
                new MixinPreflight().check(List.of(mod), new JarInjectionTargetRegistry(fixture.index()));
        assertInstanceOf(MixinPreflight.Result.Refused.class, without, "不带投影时必须照旧拒绝");

        MixinPreflight.Result with = new MixinPreflight()
                .check(List.of(mod), new JarInjectionTargetRegistry(fixture.index(), fixture.projection()));
        assertInstanceOf(MixinPreflight.Result.Accepted.class, with, "带投影后同一个目标必须通过预检");
    }

    @Test
    void projectionNeverInventsAMemberThatTheHostDoesNotDeclare(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);
        JarInjectionTargetRegistry registry =
                new JarInjectionTargetRegistry(fixture.index(), fixture.projection());

        InjectionTargetRegistry.Resolution.Unresolved unresolved = assertInstanceOf(
                InjectionTargetRegistry.Resolution.Unresolved.class,
                registry.resolve(INTERMEDIARY_CLASS, "method_99()V"));
        assertTrue(
                unresolved.refusal().detail().contains("method_99"),
                "投影失败时仍必须是带证据的拒绝: " + unresolved.refusal().detail());
    }

    private record Fixture(HostClassIndex index, HostMemberProjection projection) {}

    private static Fixture fixture(Path directory) throws IOException {
        Path classes = directory.resolve("classes");
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, "net/minecraft/entity/Entity", null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, "tick", "()V", null, null);
        method.visitCode();
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 1);
        method.visitEnd();
        writer.visitEnd();
        Path target = classes.resolve("net/minecraft/entity/Entity.class");
        Files.createDirectories(target.getParent());
        Files.write(target, writer.toByteArray());

        Path proguard = directory.resolve("client.txt");
        Files.writeString(
                proguard,
                String.join("\n", "net.minecraft.entity.Entity -> a:", "    1:1:void tick() -> a"),
                StandardCharsets.UTF_8);
        Path tiny = directory.resolve("mappings.tiny");
        Files.writeString(
                tiny,
                String.join("\n", "tiny\t2\t0\tofficial\tintermediary", "c\ta\tnet/minecraft/class_1", "\tm\t()V\ta\tmethod_1"),
                StandardCharsets.UTF_8);

        return new Fixture(
                HostClassIndex.ofClassesDirectory(classes),
                HostMemberProjection.join(
                        HostNameMappings.fromProguardText("mojmap", proguard),
                        HostNameMappings.fromTinyV2("intermediary", tiny)));
    }
}
