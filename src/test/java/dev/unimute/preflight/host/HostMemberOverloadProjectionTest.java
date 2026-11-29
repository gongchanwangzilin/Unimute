package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 同名重载 + 映射只覆盖其中一条时，投影必须**按描述符精确匹配**，不许按名字折。
 *
 * <p>真实形态（TitleScreen）：intermediary 里 {@code (II)V b → method_2251} 有对照，而 {@code ()V b}
 * 没有对照，所以真 jar 里那个空参重载仍然是混淆名 {@code b}。于是一旦按名字匹配，
 * {@code method_2251} 就可能被折到 {@code b()V} 上——**注错方法比注入失败更糟**，它会静默改掉另一条路径。
 *
 * <p>三条判据：
 * <ol>
 *   <li>描述符对不上就是解析不到，输出里要能看到试过哪些写法（近在眼前的那条也要列出来）。</li>
 *   <li>只有名字时按宿主字节码补描述符，且必须唯一；唯一才补。</li>
 *   <li>未映射的重载可以被它自己的真名解析到，但不许给它编出 intermediary 名。</li>
 * </ol>
 */
class HostMemberOverloadProjectionTest {

    private static final String MOJMAP = "mojmap";
    private static final String INTERMEDIARY = "intermediary";

    @Test
    void descriptorThatBelongsToAnotherOverloadIsRefusedNotFolded(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);

        HostMemberProjection.Resolution.Unresolved unresolved = unresolved(fixture.projection()
                .resolve(fixture.index(), MOJMAP, INTERMEDIARY, "net/minecraft/class_442", "method_2251()V"));

        assertEquals(HostMemberProjection.Reason.MEMBER_NOT_MAPPED, unresolved.reason());
        assertTrue(
                unresolved.detail().contains("method_2251()V"),
                "拒绝理由必须写出试过的写法，否则看不出它离哪条重载最近: " + unresolved.detail());
    }

    @Test
    void bareMappedNameCompletesToTheMappedOverloadOnly(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);

        HostMemberProjection.Resolution.Resolved resolved = resolved(fixture.projection()
                .resolve(fixture.index(), MOJMAP, INTERMEDIARY, "net/minecraft/class_442", "method_2251"));

        assertEquals("init(II)V", resolved.member(), "method_2251 只对应 init(II)V，不许折到未映射的 b()V");
        assertNotEquals("b()V", resolved.member());
        assertEquals(HostMemberProjection.Projection.REFERENCE_SHAPE_INCOMPLETE, resolved.projection());
    }

    @Test
    void unmappedOverloadResolvesByItsOwnRealNameWithoutInventingAMapping(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);

        HostMemberProjection.Resolution.Resolved resolved = resolved(
                fixture.projection().resolve(fixture.index(), MOJMAP, MOJMAP, "net/minecraft/TitleScreen", "b()V"));

        assertEquals("b()V", resolved.member());
        assertEquals(
                HostMemberProjection.Projection.IDENTITY,
                resolved.projection(),
                "未映射的重载没有 intermediary 名，按真名命中就是恒等，不能编一个映射出来");
    }

    @Test
    void exactDescriptorPicksTheRightOverloadAmongTwoMappedOnes(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);

        HostMemberProjection.Resolution.Resolved noArg = resolved(
                fixture.projection().resolve(fixture.index(), MOJMAP, INTERMEDIARY, "net/minecraft/class_9", "method_7()V"));
        HostMemberProjection.Resolution.Resolved withArg = resolved(fixture.projection()
                .resolve(fixture.index(), MOJMAP, INTERMEDIARY, "net/minecraft/class_9", "method_8(I)V"));

        assertEquals("tick()V", noArg.member());
        assertEquals("tick(I)V", withArg.member());
    }

    @Test
    void mappedNameWithTheOtherOverloadDescriptorIsRefused(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);

        HostMemberProjection.Resolution.Unresolved unresolved = unresolved(fixture.projection()
                .resolve(fixture.index(), MOJMAP, INTERMEDIARY, "net/minecraft/class_9", "method_7(I)V"));

        assertEquals(
                HostMemberProjection.Reason.MEMBER_NOT_MAPPED,
                unresolved.reason(),
                "method_7 是 ()V，拿 (I)V 来查必须拒绝，而不是折到同名的 tick(I)V");
    }

    private record Fixture(HostClassIndex index, HostMemberProjection projection) {}

    /**
     * 两份映射文档 + 一份 mojmap 命名的类目录，复现 TitleScreen 的形态：
     * 一个类里两条同名重载，其中只有一条在 tiny v2 里有对照。
     */
    private static Fixture fixture(Path directory) throws IOException {
        Path classes = directory.resolve("classes");
        writeClass(classes, "net/minecraft/TitleScreen", "java/lang/Object", new String[] {"init:(II)V", "b:()V"});
        writeClass(classes, "net/minecraft/Dup", "java/lang/Object", new String[] {"tick:()V", "tick:(I)V"});

        Path proguard = directory.resolve("client.txt");
        Files.writeString(
                proguard,
                String.join(
                        "\n",
                        "net.minecraft.TitleScreen -> e:",
                        "    void init(int,int) -> b",
                        "net.minecraft.Dup -> f:",
                        "    void tick() -> a",
                        "    void tick(int) -> b"),
                StandardCharsets.UTF_8);

        Path tiny = directory.resolve("mappings.tiny");
        Files.writeString(
                tiny,
                String.join(
                        "\n",
                        "tiny\t2\t0\tofficial\tintermediary",
                        "c\te\tnet/minecraft/class_442",
                        "\tm\t(II)V\tb\tmethod_2251",
                        "c\tf\tnet/minecraft/class_9",
                        "\tm\t()V\ta\tmethod_7",
                        "\tm\t(I)V\tb\tmethod_8"),
                StandardCharsets.UTF_8);

        HostMemberProjection projection = HostMemberProjection.join(
                HostNameMappings.fromProguardText(MOJMAP, proguard),
                HostNameMappings.fromTinyV2(INTERMEDIARY, tiny));
        return new Fixture(HostClassIndex.ofClassesDirectory(classes), projection);
    }

    private static HostMemberProjection.Resolution.Resolved resolved(HostMemberProjection.Resolution resolution) {
        return (HostMemberProjection.Resolution.Resolved) resolution;
    }

    private static HostMemberProjection.Resolution.Unresolved unresolved(HostMemberProjection.Resolution resolution) {
        return (HostMemberProjection.Resolution.Unresolved) resolution;
    }

    private static void writeClass(Path root, String name, String superName, String[] methods) throws IOException {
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
        writer.visitEnd();
        Path target = root.resolve(name + ".class");
        Files.createDirectories(target.getParent());
        Files.write(target, writer.toByteArray());
    }
}
