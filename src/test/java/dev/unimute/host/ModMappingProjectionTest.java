package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.host.HostNameMappings;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 模组类投影的两向判据：**有表时真的换名，没有表时说得出「没有表」**。
 *
 * <p>为什么必须有这一条：真机上出现过一次「投影被调到、写盘正常、输出与输入**逐字节相同**」——
 * 原因是产品路径只装了别名表、`tables` 恒为 0，`OfficialNames.map` 全程 identity。当时的判据
 * （`firstUnprojected`）一直在，但它依赖的数据在启动路径上是空的，于是它恒假、静默、什么也不报。
 * 所以这里的断言**只看最终字节里的描述符字符串**，不看「有没有抛异常」。
 */
class ModMappingProjectionTest {

    private static final String MOJMAP_KEY = "net/minecraft/resources/ResourceKey";

    private static final String INTERMEDIARY_KEY = "net/minecraft/class_5321";

    @AfterEach
    void reset() {
        ModByteProjection.resetForTest();
    }

    @Test
    void aMojmapTypeInsideTheClassIsRewrittenToIntermediaryWhenTheTableIsInstalled(@TempDir Path directory)
            throws IOException {
        Path tiny = directory.resolve("map.tiny");
        Files.writeString(tiny, "tiny\t2\t0\tofficial\tmojmap\tintermediary\n"
                + "c\tacp\t" + MOJMAP_KEY + "\t" + INTERMEDIARY_KEY + "\n");
        HostNameMappings table =
                HostNameMappings.fromTinyV2AllPairs(tiny).pair("mojmap", "intermediary").orElseThrow();
        assertEquals(
                INTERMEDIARY_KEY,
                table.classNameOrSame(MOJMAP_KEY),
                "正向：mojmap 名必须给出 intermediary 名（断言具体值）");
        assertEquals(
                "acp",
                table.classNameOrSame("acp"),
                "反向：obf 键在这张表里必须查不到——将来谁把装配接回 fromTinyV2 那张 obf 表，"
                        + "这条会红在这里，而不是等真机报 NoSuchFieldError");
        ModByteProjection.installTableForTest(table);

        byte[] projected = ModByteProjection.project(referenceBytes(), "com.example.Probe", "probe");

        String descriptors = new String(projected, StandardCharsets.ISO_8859_1);
        assertTrue(
                descriptors.contains("L" + INTERMEDIARY_KEY + ";"),
                "装了表就必须把字段描述符换成 intermediary：" + ModByteProjection.describeLoaded().orElse("<none>"));
        assertFalse(
                descriptors.contains("L" + MOJMAP_KEY + ";"),
                "投影后字节里不许再有 mojmap 名——留一个就是运行期 NoSuchFieldError 的来源");
    }

    @Test
    void withoutAnyTableTheSummarySaysSoAndTheAbsenceIsRecorded(@TempDir Path directory) throws IOException {
        ModByteProjection.resetForTest();

        assertEquals(
                "mod-mappings tables=0 classes=0 methods=0 fields=0 source=none",
                ModByteProjection.summaryLine(),
                "没有表时摘要行必须原样说出 tables=0 / source=none，「没有表」与「有表」是两个形态");

        ModByteProjection.project(referenceBytes(), "com.example.ProbeBare", "probe");

        List<String> gaps = ModByteProjection.drainHostGaps();
        assertTrue(
                gaps.stream().anyMatch(line -> line.contains("MOD_MAPPINGS_ABSENT")),
                "没有表时投一个引用了原版类型的类，宿主缺口里必须出现 MOD_MAPPINGS_ABSENT，"
                        + "而不是静默原样输出：" + gaps);
    }

    /**
     * 属性那条路（{@code -Dunimute.modMappings}）也必须按**命名空间对**取表，不是按列序。
     *
     * <p>为什么这一条值钱：真机上第十七轮那发设了 {@code -Dunimute.modMappings}，走的正是这条路，
     * 于是装好的装配表一次没被用到；而属性那条路此前用 {@code fromTinyV2}（第一列做键 = 混淆名
     * {@code acp}），查 mojmap 名一个都不中——`tables=1 classes=7423` 与「dump 逐字节相同」同时成立。
     * 这里断言两件：①投影真的换了名字；②摘要行说得出**哪条路赢了**（{@code source=property}）。
     */
    @Test
    void thePropertyPathAlsoProjectsAndSaysWhichSourceWon(@TempDir Path directory) throws IOException {
        Path tiny = directory.resolve("property-map.tiny");
        Files.writeString(tiny, "tiny\t2\t0\tofficial\tmojmap\tintermediary\n"
                + "c\tacp\t" + MOJMAP_KEY + "\t" + INTERMEDIARY_KEY + "\n");
        String previous = System.getProperty(ModByteProjection.SETTING_PROPERTY);
        System.setProperty(ModByteProjection.SETTING_PROPERTY, tiny.toString());
        try {
            ModByteProjection.resetForTest();

            String summary = ModByteProjection.summaryLine();
            assertTrue(
                    summary.contains("source=property"),
                    "属性那条路赢了时摘要行必须写出来，否则「哪份数据在生效」只能靠猜：" + summary);
            assertTrue(
                    summary.contains("tables=1"),
                    "属性给的那一张必须被当成投影表用上：" + summary);

            byte[] projected = ModByteProjection.project(referenceBytes(), "com.example.ProbeC", "probe");
            String descriptors = new String(projected, StandardCharsets.ISO_8859_1);
            assertTrue(
                    descriptors.contains("L" + INTERMEDIARY_KEY + ";"),
                    "属性路径也必须按 mojmap→intermediary 取表，否则投影空转：" + summary);
            assertFalse(
                    descriptors.contains("L" + MOJMAP_KEY + ";"),
                    "属性路径投影后不许留下 mojmap 名");
        } finally {
            if (previous == null) {
                System.clearProperty(ModByteProjection.SETTING_PROPERTY);
            } else {
                System.setProperty(ModByteProjection.SETTING_PROPERTY, previous);
            }
            ModByteProjection.resetForTest();
        }
    }

    /** 一个只有一处 mojmap 类型引用的类：字段声明 {@code ResourceKey key}。 */
    private static byte[] referenceBytes() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/example/Probe", null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PUBLIC, "key", "L" + MOJMAP_KEY + ";", null, null).visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
