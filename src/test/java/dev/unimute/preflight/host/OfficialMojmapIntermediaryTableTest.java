package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * {@code libs/maps/official-mojmap-intermediary-*.tiny}：原版 jar 的 official 名要能一步走到 intermediary，
 * **类与成员都要有**。
 *
 * <p>为什么两条都要钉：第四轮之前这张表只有类行，于是类名改对了（{@code renamed=7413}）而注入死在
 * {@code class_2966 没有 public method_12851()V}——产物里根本没有那个方法名，因为 {@code m}/{@code f} 行一条都没有。
 * 类行对、成员行空，看起来「表在了」，实际上半个 jar 没改。
 *
 * <p>钉的是真实产物里的两条样例与列数，不是「文件存在」：一个只剩表头的空表也能让「文件存在」绿。
 */
class OfficialMojmapIntermediaryTableTest {

    private static final String HEADER = "tiny\t2\t0\tofficial\tmojmap\tintermediary";

    @Test
    void theTableCarriesClassesAndMembersInThreeNamespaces() throws IOException {
        Path table = onlyTable();
        List<String> lines = Files.readAllLines(table, StandardCharsets.UTF_8);
        assertEquals(HEADER, lines.get(0), "namespace 顺序必须是 official -> mojmap -> intermediary: " + table);

        boolean classRow = false;
        boolean memberRow = false;
        int members = 0;
        for (String line : lines) {
            if (line.startsWith("c\t")) {
                if (line.equals("c\tacs\tnet/minecraft/server/Bootstrap\tnet/minecraft/class_2966")) {
                    classRow = true;
                }
            } else if (line.startsWith("\tm\t") || line.startsWith("\tf\t")) {
                members++;
                String[] columns = line.substring(1).split("\t", -1);
                assertEquals(5, columns.length, "成员行的列数不对（kind/desc/official/mojmap/intermediary）: " + line);
                for (int i = 1; i < columns.length; i++) {
                    assertTrue(!columns[i].isEmpty(), "成员行的空列会让重写静默跳过这条: " + line);
                }
                if (line.equals("\tm\t()V\ta\tbootStrap\tmethod_12851")) {
                    memberRow = true;
                }
            }
        }
        assertTrue(classRow, "缺 acs -> net/minecraft/server/Bootstrap -> net/minecraft/class_2966 这一行");
        assertTrue(memberRow, "缺 bootStrap()V -> method_12851 这一行：只有类行的表等于半个 jar 没改名");
        assertTrue(members > 60_000, "成员行太少，说明连接键又退化了（现在应当是 68666 行）: " + members);
    }

    /** 同目录里只允许有一张 official -> mojmap -> intermediary 表：两张并存就又要挑表。 */
    private static Path onlyTable() throws IOException {
        try (Stream<Path> paths = Files.list(Path.of("libs", "maps"))) {
            List<Path> tables = new ArrayList<>();
            paths.filter(path -> path.getFileName().toString().startsWith("official-mojmap-intermediary-"))
                    .filter(path -> path.getFileName().toString().endsWith(".tiny"))
                    .forEach(tables::add);
            assertEquals(1, tables.size(), "应当正好一张表，实际: " + tables);
            return tables.get(0);
        }
    }
}
