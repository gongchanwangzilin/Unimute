package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 索引产物必须带上<b>真实访问位</b>：产物里成员一律 {@code ACC_PUBLIC} 时，下游访问裁决
 * （{@link HostMemberAccess}）拿到的永远是 public，那道闸恒 {@code ACCESSIBLE}——它从来没拦过任何东西，
 * 而报表看起来一切正常。
 *
 * <p>这条用例的判据是「读回来的访问位等于源字节码的访问位」，不是「能不能解析」：把访问位归一化之后，
 * 解析照样全绿，只有这个比值能看见闸失效。
 */
class HostIndexAccessFidelityTest {

    @Test
    void projectedIndexKeepsTheRealAccessBits(@TempDir Path directory) throws IOException {
        Path tiny = directory.resolve("mappings.tiny");
        Files.writeString(
                tiny,
                "tiny\t2\t0\tofficial\tintermediary\n"
                        + "c\tcom/example/Foo\tnet/example/class_1\n"
                        + "\tm\t()V\ta\tmethod_1\n"
                        + "\tf\tI\tb\tfield_1\n",
                StandardCharsets.UTF_8);
        Path clientJar = directory.resolve("client.jar");
        writeClientJar(clientJar);

        HostNameMappings naming = HostNameMappings.fromTinyV2("intermediary", tiny);
        HostIndexJarBuilder.Projection projection =
                HostIndexJarBuilder.project(clientJar, directory.resolve("index.jar"), naming);
        HostClassIndex index = HostClassIndex.ofJar(projection.jar());

        Optional<HostClassIndex.ClassFacts> facts = index.facts("net.example.class_1");
        assertTrue(facts.isPresent(), "投影出来的类必须能被索引读到: " + index.classNames());
        HostClassIndex.ClassFacts declared = facts.get();

        int methodAccess = declared.methodAccess().getOrDefault("method_1()V", 0);
        assertEquals(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC,
                methodAccess,
                "方法访问位必须来自源字节码（private static），不许归一化成 PUBLIC");

        int fieldAccess = declared.fieldAccess().getOrDefault("field_1:I", 0);
        assertEquals(Opcodes.ACC_PRIVATE, fieldAccess, "字段访问位同样不许归一化成 PUBLIC");

        // 访问裁决因此能真的分档：private 成员在没有任何放宽时必须是 NOT_ACCESSIBLE。
        HostMemberAccess.AccessDecision decision = HostMemberAccess.decide(
                index, AccessWidenerView.empty(), "net.example.class_1", "method_1()V");
        assertEquals(
                HostMemberAccess.AccessVerdict.NOT_ACCESSIBLE,
                decision.verdict(),
                "访问位是真的，裁决才拦得住: " + decision.explanation());
    }

    @Test
    void projectionReportsMappedClassesHonestly(@TempDir Path directory) throws IOException {
        Path tiny = directory.resolve("mappings.tiny");
        Files.writeString(
                tiny,
                "tiny\t2\t0\tofficial\tintermediary\n"
                        + "c\tcom/example/Foo\tnet/example/class_1\n"
                        + "c\tcom/example/Bar\tcom/example/Bar\n",
                StandardCharsets.UTF_8);
        Path clientJar = directory.resolve("client.jar");
        writeClientJar(clientJar);

        HostNameMappings naming = HostNameMappings.fromTinyV2("intermediary", tiny);
        HostIndexJarBuilder.Projection projection =
                HostIndexJarBuilder.project(clientJar, directory.resolve("index.jar"), naming);

        // 修之前这一栏取的是 sources.size()，于是两个数永远是同一个值——分母是假的。
        assertEquals(2, projection.sourceClasses(), "源类数：Foo 与 Bar 两个条目");
        assertEquals(1, projection.mappedClasses(), "类名真的换过的类数：只有 Foo 换了名，Bar 保持原名");
    }

    private static void writeClientJar(Path target) throws IOException {
        ClassWriter foo = new ClassWriter(0);
        foo.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, "com/example/Foo", null, "java/lang/Object", null);
        MethodVisitor method = foo.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "a", "()V", null, null);
        method.visitCode();
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        FieldVisitor field = foo.visitField(Opcodes.ACC_PRIVATE, "b", "I", null, null);
        field.visitEnd();
        foo.visitEnd();

        ClassWriter bar = new ClassWriter(0);
        bar.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, "com/example/Bar", null, "java/lang/Object", null);
        bar.visitEnd();

        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(target))) {
            writeEntry(zip, "com/example/Foo.class", foo.toByteArray());
            writeEntry(zip, "com/example/Bar.class", bar.toByteArray());
        }
    }

    private static void writeEntry(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }
}
