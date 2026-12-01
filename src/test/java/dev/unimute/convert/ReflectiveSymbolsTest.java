package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 反射样字符串扫描：认得出符号、不把容器路径当类名、读不出来的类记「未解析」。
 *
 * <p>三条用例各钉一条边界，缺任何一条都会让「零命中」变成一个我们无法证伪的结论。
 */
class ReflectiveSymbolsTest {

    @Test
    void ldcedClassAndMemberStringsAreRecognisedWithTheirFamily(@TempDir Path directory) throws IOException {
        SourceJar jar = openFrom(directory, Map.of("com/example/Probe.class", classWithLdc(
                "net.minecraft.world.inventory.ContainerLevelAccess",
                "net.minecraft.client.renderer.RenderType$CompositeRenderType",
                "field_19919",
                "method_12345")));

        ReflectiveSymbols.Scan scan = ReflectiveSymbols.scan(jar);

        assertEquals(1, scan.classFiles(), "扫过的类条目数就是分母");
        assertEquals(
                Set.of(
                        "net.minecraft.client.renderer.RenderType$CompositeRenderType",
                        "net.minecraft.world.inventory.ContainerLevelAccess",
                        "field_19919",
                        "method_12345"),
                Set.copyOf(textsOf(scan)),
                "四族各一条，不多不少: " + textsOf(scan));
        assertEquals(ReflectiveSymbols.Family.MC_CLASS_MOJMAP_INNER, familyOf(scan, "net.minecraft.client.renderer.RenderType$CompositeRenderType"));
        assertEquals(ReflectiveSymbols.Family.MC_CLASS_MOJMAP, familyOf(scan, "net.minecraft.world.inventory.ContainerLevelAccess"));
        assertEquals(ReflectiveSymbols.Family.MC_MEMBER_FIELD, familyOf(scan, "field_19919"));
        assertEquals(ReflectiveSymbols.Family.MC_MEMBER_METHOD, familyOf(scan, "method_12345"));
        assertEquals(0, scan.unresolvedClasses());
    }

    @Test
    void nestedContainerPathsAndOrdinaryTextAreNotSymbols(@TempDir Path directory) throws IOException {
        SourceJar jar = openFrom(directory, Map.of("com/example/Quiet.class", classWithLdc(
                "META-INF/jars/lib.jar!/com/example/Lib.class",
                "net.minecraft",
                "hello world",
                "net/minecraft/class_310")));

        ReflectiveSymbols.Scan scan = ReflectiveSymbols.scan(jar);

        assertEquals(1, scan.classFiles(), "这个类确实扫过了");
        assertTrue(
                scan.symbols().isEmpty(),
                "容器路径、包前缀、普通文本与内部名形态都不是「反射引用的类名」: " + scan.symbols());
        assertEquals(0, scan.unresolvedClasses(), "读出来了、只是没有符号，与读不出来是两件事");
    }

    @Test
    void malformedConstantPoolIsCountedAsUnresolvedNotAsNoSymbols(@TempDir Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("com/example/Broken.class", new byte[] {0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08});
        entries.put("com/example/Quiet.class", classWithLdc());
        SourceJar jar = openFrom(directory, entries);

        ReflectiveSymbols.Scan scan = ReflectiveSymbols.scan(jar);

        assertEquals(2, scan.classFiles());
        assertEquals(1, scan.unresolvedClasses(), "畸形常量池的类必须能被数出来");
        String line = scan.reportLine("broken.jar");
        assertTrue(line.contains("classFiles=2"), line);
        assertTrue(line.contains("unreadable=1"), "自证行必须把「没读出来」的条数印出来: " + line);
        assertTrue(line.contains("未解析"), "理由要写清这类不算「没有反射字符串」: " + line);
    }

    @Test
    void aCleanJarWithNoSymbolsStillReportsZeroUnreadable(@TempDir Path directory) throws IOException {
        SourceJar jar = openFrom(directory, Map.of("com/example/Quiet.class", classWithLdc("hello")));

        String line = ReflectiveSymbols.scan(jar).reportLine("quiet.jar");

        assertTrue(line.contains("symbols=0"), line);
        assertTrue(line.contains("families=none"), line);
        assertTrue(line.contains("unreadable=0"), "0 条跳过要自己说 0: " + line);
    }

    private static List<String> textsOf(ReflectiveSymbols.Scan scan) {
        List<String> texts = new ArrayList<>();
        scan.symbols().forEach(symbol -> texts.add(symbol.text()));
        texts.sort(String::compareTo);
        return texts;
    }

    private static ReflectiveSymbols.Family familyOf(ReflectiveSymbols.Scan scan, String text) {
        return scan.symbols().stream()
                .filter(symbol -> symbol.text().equals(text))
                .findFirst()
                .orElseThrow(() -> new AssertionError("没认出 " + text + "：" + scan.symbols()))
                .family();
    }

    private static SourceJar openFrom(Path directory, Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        Path jarPath = directory.resolve("probe.jar");
        Files.write(jarPath, bytes.toByteArray());
        SourceJar.Outcome outcome = SourceJar.read(jarPath);
        if (outcome instanceof SourceJar.Outcome.Opened opened) {
            return opened.jar();
        }
        throw new IllegalStateException("夹具制品必须能读开：" + outcome);
    }

    /** 一个只含 ldc 常量的类：这些字符串就是「代码手里拿着的文本」。 */
    private static byte[] classWithLdc(String... constants) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(
                Opcodes.V17, Opcodes.ACC_PUBLIC, "com/example/Probe", null, "java/lang/Object", null);
        MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();
        MethodVisitor probe = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "probe", "()V", null, null);
        for (String constant : constants) {
            probe.visitLdcInsn(constant);
            probe.visitInsn(Opcodes.POP);
        }
        probe.visitInsn(Opcodes.RETURN);
        probe.visitMaxs(0, 0);
        probe.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
