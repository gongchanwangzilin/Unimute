package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 索引 jar 与源 jar 的类结构事实必须逐项一致：父类不能丢、字段不能丢、接口不能被写成普通类。
 *
 * <p>接口在 class 文件里的 {@code super_class} 就是 {@code java/lang/Object}，字段表通常为空。
 * 所以「父类是 Object 且字段为 0」既可能是接口的正常形态，也可能是我们把父类与字段写丢了——
 * 只有拿源 jar 的事实来比才分得清。这条用例比的就是这个。
 */
class HostIndexJarFidelityTest {

    @Test
    void interfaceStaysAnInterfaceAndItsMissingFieldsAreTheRealShape(@TempDir Path dir) throws IOException {
        Path source = sourceJar(dir);
        Path indexJar = HostIndexJarBuilder.project(source, dir.resolve("index.jar"), naming(dir)).jar();

        Shape shape = shapeOf(indexJar, "probe/Has");

        assertTrue(shape.isInterface(), "接口不许被投影成普通类: " + shape);
        assertEquals("java/lang/Object", shape.superName(), "接口的父类按 class 文件本来就是 Object: " + shape);
        assertEquals(0, shape.fields().size(), "接口本来没有字段，不是我们写漏: " + shape);
        assertEquals(2, shape.methodCount(), "接口的抽象方法要留着: " + shape);
    }

    @Test
    void classKeepsItsRealParentAndItsFields(@TempDir Path dir) throws IOException {
        Path source = sourceJar(dir);
        Path indexJar = HostIndexJarBuilder.project(source, dir.resolve("index.jar"), naming(dir)).jar();

        Shape leaf = shapeOf(indexJar, "probe/Leaf");
        assertEquals("probe/Base", leaf.superName(), "普通类的父类不许退化成 Object（也不许写成 null）: " + leaf);
        assertEquals(List.of("x:I", "y:Lprobe/Has;"), leaf.fields(), "字段名与描述符都要原样留着: " + leaf);
        assertEquals(List.of("probe/Has"), shapeOf(indexJar, "probe/Holder").interfaces(), "接口表要留着: " + leaf);
    }

    @Test
    void provenanceSaysHowManyInterfacesAndHowManyClassesCarryFields(@TempDir Path dir) throws IOException {
        Path source = sourceJar(dir);
        Path indexJar = HostIndexJarBuilder.project(source, dir.resolve("index.jar"), naming(dir)).jar();

        String provenance;
        try (ZipFile zip = new ZipFile(indexJar.toFile())) {
            provenance = new String(
                    zip.getInputStream(zip.getEntry("META-INF/unimute-host-index.properties")).readAllBytes(),
                    StandardCharsets.UTF_8);
        }

        assertTrue(provenance.contains("source.interfaces=1"), "接口数要让读 jar 的人一眼看到: " + provenance);
        assertTrue(
                provenance.contains("source.classes.with.fields=3"), "带字段的类数同样要写出来: " + provenance);
        assertTrue(
                provenance.matches("(?s).*generator\\.class\\.sha256=[0-9a-f]{64}.*"),
                "产物要自证由哪一版生成器产出，否则旧产物无从识别: " + provenance);
    }

    @Test
    void contentAddressedNameEmbedsTheShaAndRepeatedProjectsReuseTheSameFile(@TempDir Path dir) throws IOException {
        Path source = sourceJar(dir);
        Path output = Files.createDirectories(dir.resolve("index"));
        HostNameMappings naming = naming(dir);

        HostIndexJarBuilder.Projection first = HostIndexJarBuilder.projectAddressed(source, output, naming);
        HostIndexJarBuilder.Projection second = HostIndexJarBuilder.projectAddressed(source, output, naming);

        String fileName = first.jar().getFileName().toString();
        assertTrue(fileName.endsWith("-" + first.sha256().substring(0, 8) + ".jar"), "文件名要钉住内容: " + fileName);
        assertTrue(fileName.contains("-intermediary-"), "文件名要带命名空间，两份索引不许同名: " + fileName);
        assertEquals(first.jar(), second.jar(), "内容相同就该是同一条路径，重跑不产生第二份");
        assertEquals(first.sha256(), second.sha256(), "内容寻址下重跑的 sha 不许变");
        assertEquals(
                "1",
                HostIndexJarBuilder.verifyProvenance(second.jar()).get("source.interfaces"),
                "自证信息要能被消费方读回并核对");
    }

    @Test
    void sameInputProjectsToTheSameBytes(@TempDir Path dir) throws IOException {
        Path source = sourceJar(dir);
        HostNameMappings naming = naming(dir);

        String first = HostIndexJarBuilder.project(source, dir.resolve("first.jar"), naming).sha256();
        String second = HostIndexJarBuilder.project(source, dir.resolve("second.jar"), naming).sha256();

        assertEquals(first, second, "同一个源 jar + 同一份映射必须逐字节相同，否则「盘上那份是哪一版」无从判断");
    }

    private record Shape(String superName, boolean isInterface, List<String> fields, List<String> interfaces, int methodCount) {}

    private static Shape shapeOf(Path jar, String binary) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ZipEntry entry = zip.getEntry(binary + ".class");
            assertTrue(entry != null, "索引 jar 里没有 " + binary);
            try (InputStream raw = zip.getInputStream(entry)) {
                ClassReader reader = new ClassReader(raw);
                List<String> fields = new ArrayList<>();
                List<String> interfaces = new ArrayList<>();
                String[] head = new String[2];
                boolean[] isInterface = new boolean[1];
                int[] methods = new int[1];
                reader.accept(
                        new ClassVisitor(Opcodes.ASM9) {
                            @Override
                            public void visit(
                                    int version,
                                    int access,
                                    String name,
                                    String signature,
                                    String superName,
                                    String[] declared) {
                                head[0] = superName;
                                isInterface[0] = (access & Opcodes.ACC_INTERFACE) != 0;
                                if (declared != null) {
                                    Collections.addAll(interfaces, declared);
                                }
                            }

                            @Override
                            public FieldVisitor visitField(
                                    int access, String name, String descriptor, String signature, Object value) {
                                fields.add(name + ":" + descriptor);
                                return null;
                            }

                            @Override
                            public MethodVisitor visitMethod(
                                    int access, String name, String descriptor, String signature, String[] exceptions) {
                                methods[0]++;
                                return null;
                            }
                        },
                        ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                return new Shape(head[0], isInterface[0], fields, interfaces, methods[0]);
            }
        }
    }

    private static HostNameMappings naming(Path dir) throws IOException {
        Path tiny = dir.resolve("probe.tiny");
        Files.writeString(
                tiny,
                "tiny\t2\t0\tofficial\tintermediary\n"
                        + "c\tprobe/Has\tprobe/Has\n"
                        + "c\tprobe/Base\tprobe/Base\n"
                        + "c\tprobe/Leaf\tprobe/Leaf\n"
                        + "c\tprobe/Holder\tprobe/Holder\n",
                StandardCharsets.UTF_8);
        return HostNameMappings.fromTinyV2("intermediary", tiny);
    }

    private static Path sourceJar(Path dir) throws IOException {
        Path jar = dir.resolve("source.jar");
        try (OutputStream raw = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(raw)) {
            put(zip, "probe/Has", interfaceBytes());
            put(zip, "probe/Base", baseBytes());
            put(zip, "probe/Leaf", leafBytes());
            put(zip, "probe/Holder", holderBytes());
        }
        return jar;
    }

    private static void put(ZipOutputStream zip, String binary, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(binary + ".class"));
        zip.write(bytes);
        zip.closeEntry();
    }

    private static byte[] interfaceBytes() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V17,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT,
                "probe/Has",
                null,
                "java/lang/Object",
                null);
        abstractMethod(writer, "run", "()V");
        abstractMethod(writer, "id", "()I");
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] baseBytes() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "probe/Base", null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PUBLIC, "flag", "Z", null, null).visitEnd();
        concreteMethod(writer, "<init>", "()V");
        concreteMethod(writer, "tick", "()V");
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] leafBytes() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "probe/Leaf", null, "probe/Base", null);
        writer.visitField(Opcodes.ACC_PUBLIC, "x", "I", null, null).visitEnd();
        writer.visitField(Opcodes.ACC_PUBLIC, "y", "Lprobe/Has;", null, null).visitEnd();
        concreteMethod(writer, "tick", "()V");
        concreteMethod(writer, "go", "()Lprobe/Has;");
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] holderBytes() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V17, Opcodes.ACC_PUBLIC, "probe/Holder", null, "java/lang/Object", new String[] {"probe/Has"});
        writer.visitField(Opcodes.ACC_PUBLIC, "has", "Lprobe/Has;", null, null).visitEnd();
        concreteMethod(writer, "run", "()V");
        concreteMethod(writer, "id", "()I");
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void abstractMethod(ClassWriter writer, String name, String descriptor) {
        MethodVisitor visitor = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, name, descriptor, null, null);
        visitor.visitEnd();
    }

    private static void concreteMethod(ClassWriter writer, String name, String descriptor) {
        MethodVisitor visitor = writer.visitMethod(Opcodes.ACC_PUBLIC, name, descriptor, null, null);
        visitor.visitCode();
        visitor.visitInsn(descriptor.endsWith(")I") ? Opcodes.ICONST_0 : Opcodes.RETURN);
        visitor.visitMaxs(1, 1);
        visitor.visitEnd();
    }
}
