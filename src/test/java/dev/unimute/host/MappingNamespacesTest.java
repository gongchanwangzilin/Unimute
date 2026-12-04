package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
     * 端到端：整份重写这条路只认一种表——第一列字面 {@code official} 的三列表（它描述原版 jar 里的混淆名）。
     *
     * <p>两个方向都钉，缺一个就留下事故的输入端：
     * <ul>
     *   <li>两列表 {@code mojmap intermediary}：<b>必须带码拒绝</b>。它的两列都不是混淆名，拿它重写官方名 jar
     *       一个类都不会改名，而 {@code missing} 那一栏对这一形态免疫（产出保留原名 ⇒ 两个条件同时为假）。</li>
     *   <li>三列表 {@code official mojmap intermediary}：<b>必须真的改名</b>，而且要读到改名后的实际类名；
     *       「名字本来就是最终名」的类原样保留，不许被当查不到而丢掉。</li>
     * </ul>
     *
     * <p>为什么不能只钉「不抛」：{@code in=N renamed=0} 这个形态恰恰是「什么都没做，也没报错」，
     * 只看没炸等于没检查。
     */
    @Test
    void wholeJarRewriteFeedsTinyRemapperTheResolvedNamespace(@TempDir Path directory) throws Exception {
        Path obfuscatedJar = jar(directory.resolve("vanilla.jar"), "acs");
        Path twoColumns = table(directory, "mojmap.tiny", "tiny\t2\t0\tmojmap\tintermediary",
                List.of("c\tacs\tnet/minecraft/Foo\tnet/minecraft/class_2966"));

        MappingNamespaces.NamespaceRefused refused = assertThrows(MappingNamespaces.NamespaceRefused.class,
                () -> GameClassRemap.apply(twoColumns, obfuscatedJar, List.of()),
                "两列表喂整份重写必须被拒：它两列都不是混淆名，一个类都不会改名");

        assertEquals(MappingNamespaces.NAMESPACE_COLUMN_ABSENT, refused.code(),
                "拒绝要带码（外部脚本只能按码聚合，不许从文本里猜）: " + refused.getMessage());
        assertTrue(refused.getMessage().contains("tiny 2 0 mojmap intermediary"),
                "诊断里必须贴出实际表头，否则读的人核不动: " + refused.getMessage());

        Path threeColumns = table(directory, "official.tiny", "tiny\t2\t0\tofficial\tmojmap\tintermediary",
                List.of("c\tacs\tnet/minecraft/Foo\tnet/minecraft/class_2966"));
        Path both = directory.resolve("both.jar");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(both))) {
            for (String internal : List.of("acs", "class_1234")) {
                ClassWriter writer = new ClassWriter(0);
                writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internal, null,
                        "java/lang/Object", null);
                writer.visitEnd();
                out.putNextEntry(new ZipEntry(internal + ".class"));
                out.write(writer.toByteArray());
                out.closeEntry();
            }
        }

        Map<String, byte[]> remapped = GameClassRemap.apply(threeColumns, both, List.of());

        assertTrue(remapped.containsKey("net/minecraft/class_2966"),
                "三列表里 official 列查得到 acs ⇒ class_2966，整份重写必须真的改名: " + remapped.keySet());
        assertFalse(remapped.containsKey("acs"),
                "混淆名不许留在产出里，否则下游按 acs 取不到字节: " + remapped.keySet());
        assertTrue(remapped.containsKey("class_1234"),
                "表里没有、名字本来就已是最终名的类必须原样保留（上游不混淆的那批就是这个形态）: "
                        + remapped.keySet());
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
