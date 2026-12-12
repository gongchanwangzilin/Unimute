package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 「重写产出 → 宿主加载器」这一段不许丢类：{@link RemappedGameClasses#allBytes()} 里有的每一个名字，
 * {@link HostClassLoader#openRemapped} 建出来的加载器都必须加载得到。
 *
 * <p><b>为什么这条单独存在。</b>parity 夹具上出现过「重写产出里有 {@code net/minecraft/class_9999}、
 * 装配却报 {@code GAME_MAIN_ABSENT}」——那一段的调用形如
 * {@code openRemapped(hostJar, injection.transformedClasses(), names, libraries)}。本用例先用
 * {@code allBytes()} 把「这一段本身是好的」钉住（正例），并把三段的名字集合逐段打出来，
 * 好让下一次「丢在哪一步」不用再猜。
 */
class RemapToLoaderKeepsEveryClassTest {

    private static final String OFFICIAL = "net/minecraft/client/main/Main";
    private static final String INTERMEDIARY = "net/minecraft/class_9999";

    @Test
    void everyRewrittenClassIsLoadableFromTheHostLoader(@TempDir Path directory) throws Exception {
        Path jar = hostJar(directory.resolve("host"));
        Path table = tiny(directory);
        IntermediaryNames names = IntermediaryNames.load(table, jar);

        Map<String, byte[]> official = HostClassLoader.readClasses(jar);
        assertEquals(java.util.Set.of(OFFICIAL), official.keySet(), "夹具里只有那个入口类");

        Map<String, byte[]> rewritten = names.remappedGameClasses(List.of());
        assertEquals(java.util.Set.of(INTERMEDIARY), rewritten.keySet(),
                "整份重写的产出键必须是 intermediary 名");

        RemappedGameClasses prepared = RemappedGameClasses.prepare(official, names, List.of());
        Map<String, byte[]> all = prepared.allBytes();
        assertEquals(java.util.Set.of(INTERMEDIARY), all.keySet(),
                "prepare(...).allBytes() 必须原样带上重写产出的全部类");

        HostClassLoader loader = HostClassLoader.openRemapped(jar, all, names, List.of());
        Class<?> loaded = loader.loadClass("net.minecraft.class_9999");
        assertEquals("net.minecraft.class_9999", loaded.getName(),
                "重写产出里有的类，宿主加载器必须加载得到");
        // 资源面（getResource）没有一起断言：宿主加载器只承诺类解析这一条，
        // 按资源查字节是另一条契约，验它要在那个契约自己的用例里（记在这里，免得下次以为是漏了）。
    }

    private static Path hostJar(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(OFFICIAL + ".class", mainClassBytes());
        return ModJarBuilder.write(directory, "host.jar", entries);
    }

    private static byte[] mainClassBytes() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, OFFICIAL, null, "java/lang/Object", null);
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static Path tiny(Path directory) throws IOException {
        Path t = directory.resolve("mappings.tiny");
        Files.writeString(
                t,
                "tiny\t2\t0\tofficial\tmojmap\tintermediary\n"
                        + "c\t" + OFFICIAL + "\t" + OFFICIAL + "\t" + INTERMEDIARY + "\n",
                StandardCharsets.UTF_8);
        return t;
    }
}
