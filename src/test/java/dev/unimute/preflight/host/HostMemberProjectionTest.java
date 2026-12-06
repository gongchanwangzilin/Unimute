package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 成员级双向投影的固定样本：不联网、不需要真实客户端 jar。
 *
 * <p>样本造四个混淆类（{@code a}/{@code b}/{@code c}/{@code d}），用一份 ProGuard 文本与一份 Tiny v2 文本
 * 描述同一套混淆坐标，再把「混淆类按 mojmap 建索引 + 制品按 intermediary 写目标」这个真实配置复现出来。
 * 断言覆盖五类事实：成员映射命中、对照记在父类上仍能命中、字段级命中、名字已是最终名只差描述符，以及
 * 查不到时的原因码与证据。
 */
class HostMemberProjectionTest {

    private static final String MOJMAP = "mojmap";
    private static final String INTERMEDIARY = "intermediary";

    @Test
    void intermediaryMethodResolvesToTheMojmapDeclaration(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);

        HostMemberProjection.Resolution.Resolved result = resolved(fixture.projection()
                .resolve(fixture.index(), MOJMAP, INTERMEDIARY, "net/minecraft/Entity", "method_1()V"));

        assertEquals("tick()V", result.member());
        assertEquals("net.minecraft.Entity", result.declaredBy());
        assertEquals(HostMemberProjection.Projection.MAPPED, result.projection());
    }

    @Test
    void memberMappedOnTheSuperClassStillResolves(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);

        HostMemberProjection.Resolution.Resolved result = resolved(fixture.projection()
                .resolve(fixture.index(), MOJMAP, INTERMEDIARY, "net/minecraft/LocalPlayer", "method_1()V"));

        assertEquals("tick()V", result.member());
        assertEquals("net.minecraft.Entity", result.declaredBy(), "声明者是父类，不是清单里写的子类");
    }

    @Test
    void fieldTargetsResolveToo(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);

        HostMemberProjection.Resolution.Resolved result = resolved(fixture.projection()
                .resolve(fixture.index(), MOJMAP, INTERMEDIARY, "net/minecraft/Holder", "field_2:I"));

        assertEquals("count:I", result.member());
        assertEquals(HostNameMappings.MemberKind.FIELD, result.kind());
    }

    @Test
    void descriptorOnlyHybridResolvesWhenTheNameIsAlreadyFinal(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);

        HostMemberProjection.Resolution.Resolved result = resolved(fixture.projection()
                .resolve(fixture.index(), MOJMAP, INTERMEDIARY, "net/minecraft/Holder", "owner:Lnet/minecraft/class_1;"));

        assertEquals("owner:Lnet/minecraft/Entity;", result.member());
        assertEquals(HostMemberProjection.Projection.DESCRIPTOR_ONLY, result.projection());
    }

    @Test
    void nameOnlyReferenceGetsItsDescriptorFromTheHostBytecode(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);

        HostMemberProjection.Resolution.Resolved result = resolved(
                fixture.projection().resolve(fixture.index(), MOJMAP, INTERMEDIARY, "net/minecraft/class_1", "method_1"));

        assertEquals("tick()V", result.member(), "描述符必须是宿主字节码里那一条，不是猜的");
        assertEquals(HostMemberProjection.Projection.REFERENCE_SHAPE_INCOMPLETE, result.projection());
        assertEquals("net.minecraft.Entity", result.declaredBy());
    }

    @Test
    void nameOnlyReferenceThatMatchesTwoMembersIsRefused(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);

        HostMemberProjection.Resolution.Unresolved unresolved = unresolved(
                fixture.projection().resolve(fixture.index(), MOJMAP, INTERMEDIARY, "net/minecraft/class_2", "field_2"));

        assertEquals(
                HostMemberProjection.Reason.MEMBER_NAME_AMBIGUOUS,
                unresolved.reason(),
                "方法与字段同名时不许挑一个，必须要求补描述符");
        assertTrue(unresolved.detail().contains("count:I"), unresolved.detail());
        assertTrue(unresolved.detail().contains("count()I"), unresolved.detail());
    }

    @Test
    void unmappedMemberIsReportedWithEvidenceInsteadOfGuessed(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);

        HostMemberProjection.Resolution.Unresolved unresolved = unresolved(fixture.projection()
                .resolve(fixture.index(), MOJMAP, INTERMEDIARY, "net/minecraft/Entity", "method_99()V"));

        assertEquals(HostMemberProjection.Reason.MEMBER_NOT_MAPPED, unresolved.reason());
        assertTrue(unresolved.detail().contains("尝试过的写法"), "未解析必须写出试过哪些写法: " + unresolved.detail());
        assertTrue(unresolved.detail().contains("method_99"), unresolved.detail());
    }

    @Test
    void classThatIsNotHostProvidedSaysSo(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);

        HostMemberProjection.Resolution.Unresolved unresolved = unresolved(fixture.projection()
                .resolve(fixture.index(), MOJMAP, INTERMEDIARY, "com/example/Mod", "run()V"));

        assertEquals(HostMemberProjection.Reason.CLASS_NOT_MAPPED_AND_NOT_INDEXED, unresolved.reason());
        assertTrue(unresolved.detail().contains("宿主提供的类"), unresolved.detail());
    }

    private static HostMemberProjection.Resolution.Resolved resolved(HostMemberProjection.Resolution resolution) {
        assertTrue(
                resolution instanceof HostMemberProjection.Resolution.Resolved,
                "期望解析成功，实际: " + resolution);
        return (HostMemberProjection.Resolution.Resolved) resolution;
    }

    private static HostMemberProjection.Resolution.Unresolved unresolved(HostMemberProjection.Resolution resolution) {
        assertTrue(
                resolution instanceof HostMemberProjection.Resolution.Unresolved,
                "期望解析失败，实际: " + resolution);
        return (HostMemberProjection.Resolution.Unresolved) resolution;
    }

    private record Fixture(HostClassIndex index, HostMemberProjection projection) {}

    /** 混淆客户端 jar 的 mojmap 投影索引 + 两套映射文档，组成一份可解析的投影。 */
    private static Fixture fixture(Path directory) throws IOException {
        Path classes = directory.resolve("classes");
        writeClass(
                classes,
                "net/minecraft/Entity",
                "java/lang/Object",
                new String[] {"net/minecraft/Tickable"},
                new String[] {"tick:()V"},
                new String[0]);
        writeClass(
                classes, "net/minecraft/Tickable", "java/lang/Object", new String[0], new String[] {"tick:()V"}, new String[0]);
        writeClass(classes, "net/minecraft/LocalPlayer", "net/minecraft/Entity", new String[0], new String[0], new String[0]);
        writeClass(
                classes,
                "net/minecraft/Holder",
                "java/lang/Object",
                new String[0],
                new String[] {"count:()I"},
                new String[] {"count:I", "owner:Lnet/minecraft/Entity;"});

        Path proguard = directory.resolve("client.txt");
        Files.writeString(
                proguard,
                String.join(
                        "\n",
                        "net.minecraft.Entity -> a:",
                        "    1:1:void tick() -> a",
                        "net.minecraft.Tickable -> d:",
                        "    void tick() -> a",
                        "net.minecraft.LocalPlayer -> c:",
                        "net.minecraft.Holder -> b:",
                        "    int count -> a",
                        "    net.minecraft.Entity owner -> c",
                        "    1:1:int count() -> e"),
                StandardCharsets.UTF_8);
        Path tiny = directory.resolve("mappings.tiny");
        Files.writeString(
                tiny,
                String.join(
                        "\n",
                        "tiny\t2\t0\tmojmap\tintermediary",
                        "c\tnet/minecraft/Entity\tnet/minecraft/class_1",
                        "\tm\t()V\ttick\tmethod_1",
                        "c\tnet/minecraft/Tickable\tnet/minecraft/class_4",
                        "\tm\t()V\ttick\tmethod_1",
                        "c\tnet/minecraft/LocalPlayer\tnet/minecraft/class_3",
                        "c\tnet/minecraft/Holder\tnet/minecraft/class_2",
                        "\tf\tI\tcount\tfield_2",
                        "\tf\tLnet/minecraft/Entity;\towner\tfield_3",
                        "\tm\t()I\tcount\tmethod_9"),
                StandardCharsets.UTF_8);

        HostNameMappings mojmapSide = HostNameMappings.fromProguardText(MOJMAP, proguard);
        HostNameMappings intermediarySide = HostNameMappings.fromTinyV2(INTERMEDIARY, tiny);
        return new Fixture(
                HostClassIndex.ofClassesDirectory(classes), HostMemberProjection.join(mojmapSide, intermediarySide));
    }

    private static void writeClass(
            Path root, String name, String superName, String[] interfaces, String[] methods, String[] fields)
            throws IOException {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, name, null, superName, interfaces);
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
        Path target = root.resolve(name + ".class");
        Files.createDirectories(target.getParent());
        Files.write(target, writer.toByteArray());
    }
}
