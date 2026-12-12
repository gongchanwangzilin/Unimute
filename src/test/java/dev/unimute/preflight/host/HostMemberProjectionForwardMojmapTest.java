package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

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
 * 正向投影（{@code mojmap → intermediary}）在**成员名写成 mojmap 时**必须产出 MAPPED 候选。
 *
 * <p>为什么单独钉这一条：正向表按「mojmap 类名 + mojmap 名字 + mojmap 描述符」建键，而此前它只在
 * {@code memberNamespace == intermediary} 时被查询——那正是它的键永远对不上的那一格。于是
 * 「目标类写 mojmap、成员也写 mojmap」这一类（Mixin 的 {@code @Inject(method = "tick()V")} 落在
 * mojmap 制品里）只能落到 IDENTITY 候选，索引里没有同名成员时报 {@code MEMBER_NOT_MAPPED}——
 * 看起来像「成员不存在」，其实是我们的正向表从来没被问过。
 *
 * <p>样本与 {@link HostMemberProjectionTest} 同一套混淆坐标，索引按产品形态建（intermediary 名）再用
 * {@link HostClassIndex#answering} 接上 mojmap 别名——真实装配就是这么接的。
 */
class HostMemberProjectionForwardMojmapTest {

    private static final String MOJMAP = "mojmap";
    private static final String INTERMEDIARY = "intermediary";

    @Test
    void mojmapMemberOnTheTargetClassResolvesThroughTheForwardTable(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);

        HostMemberProjection.Resolution.Resolved result = assertInstanceOf(
                HostMemberProjection.Resolution.Resolved.class,
                fixture.projection().resolve(
                        fixture.index(), MOJMAP, MOJMAP, "net/minecraft/Entity", "tick()V"),
                "成员名与类名都是 mojmap 时，正向表必须给出 MAPPED 候选");

        assertEquals("method_1()V", result.member());
        assertEquals(HostMemberProjection.Projection.MAPPED, result.projection());
        assertEquals("net.minecraft.Entity", result.declaredBy());
    }

    @Test
    void unknownMojmapMemberStillRefusesInsteadOfInventingAMatch(@TempDir Path directory) throws IOException {
        Fixture fixture = fixture(directory);

        HostMemberProjection.Resolution resolution = fixture.projection().resolve(
                fixture.index(), MOJMAP, MOJMAP, "net/minecraft/Entity", "missing()V");

        HostMemberProjection.Resolution.Unresolved unresolved = assertInstanceOf(
                HostMemberProjection.Resolution.Unresolved.class, resolution, "表里没有的成员不许被投出来");
        assertEquals(HostMemberProjection.Reason.MEMBER_NOT_MAPPED, unresolved.reason());
    }

    private record Fixture(HostClassIndex index, HostMemberProjection projection) {}

    private static Fixture fixture(Path directory) throws IOException {
        Path classes = directory.resolve("classes");
        writeClass(classes, "net/minecraft/class_1", "java/lang/Object", new String[0],
                new String[] {"method_1:()V"}, new String[0]);

        Path proguard = directory.resolve("client.txt");
        Files.writeString(
                proguard,
                String.join(
                        "\n",
                        "net.minecraft.Entity -> a:",
                        "    1:1:void tick() -> a"),
                StandardCharsets.UTF_8);
        Path tiny = directory.resolve("mappings.tiny");
        Files.writeString(
                tiny,
                String.join(
                        "\n",
                        "tiny\t2\t0\tmojmap\tintermediary",
                        "c\tnet/minecraft/Entity\tnet/minecraft/class_1",
                        "\tm\t()V\ttick\tmethod_1"),
                StandardCharsets.UTF_8);

        HostNameMappings mojmapSide = HostNameMappings.fromProguardText(MOJMAP, proguard);
        HostNameMappings intermediarySide = HostNameMappings.fromTinyV2(INTERMEDIARY, tiny);
        HostMemberProjection projection = HostMemberProjection.join(mojmapSide, intermediarySide);
        return new Fixture(HostClassIndex.ofClassesDirectory(classes).answering(projection), projection);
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
