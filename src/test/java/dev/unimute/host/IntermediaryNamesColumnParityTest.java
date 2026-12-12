package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
 * 同一张 tiny 表，两条路径必须看见同一个名字：{@code GameClassRemap}（整份重写）与
 * {@link IntermediaryNames#mapClass}（运行时查名字）。
 *
 * <p><b>为什么这条最小用例值得单独存在。</b>在 parity 夹具上出现过「重写产出 {@code class_9999}、
 * 而 {@code mapClass} 把同一个官方名映射回原名」的形态——那意味着任何用同一张表的两条路径会互相看不见
 * 对方的类，症状离现场很远（{@code GAME_MAIN_ABSENT}）。本用例先把「两条路径取的是同一个源列」这件事
 * 钉住，不起装配、不起游戏。
 */
class IntermediaryNamesColumnParityTest {

    private static final String OFFICIAL = "net/minecraft/client/main/Main";
    private static final String INTERMEDIARY = "net/minecraft/class_9999";

    @Test
    void remapAndMapClassAgreeOnTheSameName(@TempDir Path directory) throws Exception {
        Path jar = hostJar(directory.resolve("host"));
        Path table = tiny(directory);

        // (1) 运行时查名字这一条。
        IntermediaryNames names = IntermediaryNames.load(table, jar);
        assertEquals(INTERMEDIARY, names.mapClass(OFFICIAL),
                "mapClass 必须把官方名映射成 intermediary 名；返回原名说明这条路径没有读到这张表的这一列");

        // (2) 整份重写那一条：产出必须按 intermediary 名给键。
        Map<String, byte[]> remapped = GameClassRemap.apply(table, jar, List.of());
        assertTrue(remapped.containsKey(INTERMEDIARY),
                "整份重写的产出键必须是 " + INTERMEDIARY + "，实际=" + remapped.keySet());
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
        Path table = directory.resolve("mappings.tiny");
        Files.writeString(
                table,
                "tiny\t2\t0\tofficial\tmojmap\tintermediary\n"
                        + "c\t" + OFFICIAL + "\t" + OFFICIAL + "\t" + INTERMEDIARY + "\n",
                StandardCharsets.UTF_8);
        return table;
    }
}
