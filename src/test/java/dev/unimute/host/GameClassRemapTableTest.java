package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 整份重写只认一种表：{@code tiny 2 0 official mojmap intermediary}（第一列是**混淆名**）。
 *
 * <p>为什么要有这一组：真机事故里喂进去的是 {@code tiny 2 0 mojmap intermediary}——两列都不是混淆名，
 * 而输入 jar 里的类是 {@code acs}。重写安静地跑完，**7436 个类一个都没改名**，而 `missing=0` 照样成立，
 * 因为那个判据的两个条件（原名不在产出里、翻出来的名字不在产出里）在空转时同时为假。
 * 症状最后跑到很远的地方（{@code BOOTSTRAP_FALLBACK_UNRESOLVED}）。
 *
 * <p>这三条用例分别钉：①别名表被拒；②三列表查得到 {@code acs → class_2966}；③`in=N renamed=0`
 * 这个「什么都没做」的形态会被当场判失败，而不是印一行看起来正常的数。
 */
class GameClassRemapTableTest {

    private static final String TWO_COLUMN = "tiny\t2\t0\tmojmap\tintermediary\n";

    @Test
    void mojmapFirstTableIsRefusedInsteadOfRenamingNothing(@TempDir Path directory) throws IOException {
        Path jar = jar(directory.resolve("vanilla.jar"), Map.of("acs", classBytes("acs")));
        Path mappings = table(directory.resolve("mojmap.tiny"), TWO_COLUMN
                + "c\tnet/minecraft/Foo\tnet/minecraft/class_2966\n");

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> GameClassRemap.apply(mappings, jar, java.util.List.of()));

        String message = rootMessage(refused);
        assertTrue(message.contains(MappingNamespaces.NAMESPACE_COLUMN_ABSENT),
                "拒绝必须带码（不然外部脚本只能从文本里猜）: " + message);
        assertTrue(message.contains("official"), "理由里要说清它要的是第一列字面 official 的三列表: " + message);
        assertTrue(message.contains("mojmap"), "理由里要贴出实际表头，否则读的人核不动: " + message);
    }

    @Test
    void threeColumnTableRenamesAnObfuscatedClassAndKeepsAnAlreadyIntermediaryOne(@TempDir Path directory)
            throws IOException {
        Path jar = jar(directory.resolve("vanilla.jar"), Map.of(
                "acs", classBytes("acs"),
                // 已经是最终名的类：上游不混淆的那批（DontObfuscate / blaze3d）就是这个形态，
                // 表里没有它，重写后必须原样保留，不许被当「查不到」而丢掉。
                "class_1234", classBytes("class_1234")));
        Path mappings = table(directory.resolve("official.tiny"), """
                tiny\t2\t0\tofficial\tmojmap\tintermediary
                c\tacs\tnet/minecraft/Foo\tnet/minecraft/class_2966
                """);

        Map<String, byte[]> remapped = GameClassRemap.apply(mappings, jar, java.util.List.of());

        assertTrue(remapped.containsKey("net/minecraft/class_2966"),
                "三列表里 official 列查得到 acs ⇒ class_2966（这正是事故里取不到的那一步）: " + remapped.keySet());
        assertFalse(remapped.containsKey("acs"), "混淆名不许留在产出里，否则下游按 acs 取不到字节: " + remapped.keySet());
        assertTrue(remapped.containsKey("class_1234"),
                "表里没有、而名字本来就是最终名的类必须原样保留: " + remapped.keySet());
    }

    @Test
    void noRenameAtAllIsAFailureNotAQuietZero(@TempDir Path directory) throws IOException {
        Path jar = jar(directory.resolve("vanilla.jar"), Map.of("acs", classBytes("acs")));
        // 三列表形态合法，但这张表把 acs 映射成 acs：一个类都不会改名——正是事故那一发在字节上发生的事。
        Path mappings = table(directory.resolve("identity.tiny"), """
                tiny\t2\t0\tofficial\tmojmap\tintermediary
                c\tacs\tnet/minecraft/Foo\tacs
                """);

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> GameClassRemap.apply(mappings, jar, java.util.List.of()));

        String message = rootMessage(refused);
        assertTrue(message.contains("renamed=0"), "`in=N renamed=0` 这个形态必须被点名，它就是「什么都没做」: " + message);
        assertTrue(message.contains(MappingNamespaces.NAMESPACE_COLUMN_ABSENT), "拒绝要带码: " + message);
    }

    private static String rootMessage(Throwable failed) {
        StringBuilder text = new StringBuilder();
        for (Throwable current = failed; current != null; current = current.getCause()) {
            text.append(current.getMessage() == null ? "" : current.getMessage()).append('\n');
        }
        return text.toString();
    }

    private static Path table(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private static Path jar(Path file, Map<String, byte[]> entries) throws IOException {
        Files.createDirectories(file.getParent());
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey() + ".class"));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
        return file;
    }

    private static byte[] classBytes(String internalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null, "java/lang/Object", null);
        writer.visitEnd();
        return writer.toByteArray();
    }
}
