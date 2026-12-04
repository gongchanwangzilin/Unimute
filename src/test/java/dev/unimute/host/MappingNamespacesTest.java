package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 命名空间词汇的解析：产品说「官方名（official）」，表头里那一列可能叫 {@code mojmap}。
 *
 * <p>真机事故：{@code tiny 2 0 mojmap intermediary} 的表配上产品词汇 {@code official}，整份重写在第一步抛
 * {@code RuntimeException: invalid new source ns official: not in [intermediary] or mojmap}——启动停在重写
 * 之前，而真实原因是**我们拿产品词汇当表词汇**。两条判据分别守两个方向：该认得出来的要认得出来，
 * 认不出来的要带码拒并交出表里实际的列。
 */
class MappingNamespacesTest {

    private static final String SELF_CLASS = "net/minecraft/client/Main";

    @Test
    void officialResolvesToTheMojmapColumnOfOur1201Table(@TempDir Path directory) throws IOException {
        MappingNamespaces.Table table = MappingNamespaces.tableOf(
                table(directory, "mojmap.tiny", "tiny\t2\t0\tmojmap\tintermediary", List.of()));

        assertEquals("mojmap", MappingNamespaces.columnFor(table, MappingNamespaces.OFFICIAL),
                "我们自己的 1.20.1 表把官方名一列写成 mojmap：产品词汇 official 必须解析到它，"
                        + "否则喂给 tiny-remapper 就是 invalid new source ns");
        assertEquals("intermediary", MappingNamespaces.columnFor(table, MappingNamespaces.INTERMEDIARY));
        assertEquals(1, MappingNamespaces.nameCellIndex(table, MappingNamespaces.OFFICIAL),
                "tiny 2 的 c 行第一格是行类型，名字从第二格起：official 在 columns[0] ⇒ 单元列号 1");
        assertEquals(2, MappingNamespaces.nameCellIndex(table, MappingNamespaces.INTERMEDIARY));
    }

    @Test
    void officialPrefersItsCanonicalSpellingWhenBothColumnsExist(@TempDir Path directory) throws IOException {
        MappingNamespaces.Table table = MappingNamespaces.tableOf(
                table(directory, "official.tiny", "tiny\t2\t0\tofficial\tmojmap\tintermediary", List.of()));

        assertEquals("official", MappingNamespaces.columnFor(table, MappingNamespaces.OFFICIAL),
                "同一张表两列都在时按产品词汇的规范写法取 official，不按列序取第一个");
        assertEquals(3, MappingNamespaces.nameCellIndex(table, MappingNamespaces.INTERMEDIARY),
                "多一列时列号必须跟着表头走：写死 1/2 会把 mojmap 当成 intermediary");
    }

    @Test
    void aTableWithoutAnOfficialColumnIsRefusedListingActualColumns(@TempDir Path directory) throws IOException {
        Path mappings = table(directory, "no-official.tiny", "tiny\t2\t0\tintermediary\tnamed", List.of());

        MappingNamespaces.NamespaceRefused refused = assertThrows(MappingNamespaces.NamespaceRefused.class,
                () -> MappingNamespaces.columnFor(MappingNamespaces.tableOf(mappings), MappingNamespaces.OFFICIAL));

        assertEquals(MappingNamespaces.NAMESPACE_COLUMN_ABSENT, refused.code(),
                "拒绝必须带码：这一族是「这张表不能用于这次投影」，归我方债");
        String message = refused.getMessage();
        assertTrue(message.contains("missing-namespace=official"), "理由必须点名缺的是哪一套身份: " + message);
        assertTrue(message.contains("[intermediary, named]"), "理由必须把表里实际有哪些列原样列出: " + message);
        assertTrue(message.contains("tiny 2 0 intermediary named"), "理由必须附 header 原文，否则无从复核: " + message);
    }

    /**
     * 端到端：同一份表走整份重写这条路，不再抛 {@code invalid new source ns official}。
     *
     * <p>只断言「不抛 + 产出了改过名的类」——重写本身对不对是 tiny-remapper 的判据，这里验的是
     * 「我们喂给它的命名空间是从表头解析出来的」这一件事。
     */
    @Test
    void wholeJarRewriteFeedsTinyRemapperTheResolvedNamespace(@TempDir Path directory) throws Exception {
        Path mappings = table(directory, "mojmap.tiny", "tiny\t2\t0\tmojmap\tintermediary",
                List.of("c\t" + SELF_CLASS + "\tnet/minecraft/class_310"));
        Path jar = jar(directory.resolve("vanilla.jar"), SELF_CLASS);

        Map<String, byte[]> remapped = GameClassRemap.apply(mappings, jar, List.of());

        assertTrue(remapped.containsKey("net/minecraft/class_310"),
                "official 那一列在表里叫 mojmap 时，整份重写必须照样跑起来并把类改到 intermediary 名；"
                        + "产出=" + remapped.keySet());
    }

    // ---------------------------------------------------------------- fixtures

    private static Path table(Path directory, String name, String header, List<String> rows) throws IOException {
        Files.createDirectories(directory);
        Path file = directory.resolve(name);
        StringBuilder text = new StringBuilder(header).append('\n');
        for (String row : rows) {
            text.append(row).append('\n');
        }
        Files.writeString(file, text.toString(), StandardCharsets.UTF_8);
        return file;
    }

    private static Path jar(Path target, String className) throws IOException {
        Files.createDirectories(target.getParent());
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        String internal = className.replace('.', '/');
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internal, null, "java/lang/Object", null);
        MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitVarInsn(Opcodes.ALOAD, 0);
        constructor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(0, 0);
        constructor.visitEnd();
        writer.visitEnd();
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(target))) {
            out.putNextEntry(new ZipEntry(internal + ".class"));
            out.write(writer.toByteArray());
            out.closeEntry();
        }
        return target;
    }
}
