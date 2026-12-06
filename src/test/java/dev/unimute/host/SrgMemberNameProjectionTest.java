package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.host.MappingTables;
import dev.unimute.preflight.host.ModProjectionTables;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * SRG **成员名**这一半的投影：正例必须真的换成 intermediary，反例必须原样保留**并记缺口**。
 *
 * <p>真机形态（第二十二轮，dist {@code 27b70e6b}）：
 * {@code NoSuchFieldError: Class net.minecraft.class_7924 does not have member field
 * 'net.minecraft.class_5321 f_279569_'}——类名与描述符都投过去了，只有字段名留在 SRG。
 * 成因不是「表里没有这一行」（{@code srg-intermediary-a11f5271.tiny} 里明明有
 * {@code f_279569_ → field_44688}），而是**装配只装了 mojmap→intermediary 那一张**，
 * 成员名索引 {@code srgMethods/srgFields} 因此恒空。
 *
 * <p>第二半（2026-12-06 审计 A）：那张表在发行物里位于加载器 jar 的
 * {@code META-INF/unimute/maps/} 下，而过去的读取点只认文件系统 {@code libs/maps/}——
 * **表发出去却没人读**。所以这里的三张表都用**一个 jar** 提供，走 classpath 那条路。
 */
class SrgMemberNameProjectionTest {

    private static final String REGISTRIES = "net/minecraft/core/registries/Registries";

    private static final String REGISTRIES_INTERMEDIARY = "net/minecraft/class_7924";

    private static final String SRG_REGISTRIES = "net/minecraft/src/C_5264_";

    private static final String RESOURCE_KEY = "net/minecraft/resources/ResourceKey";

    private static final String RESOURCE_KEY_INTERMEDIARY = "net/minecraft/class_5321";

    /** 真机上那个字段：{@code Registries.CREATIVE_MODE_TAB}，SRG 名 {@code f_279569_}。 */
    private static final String SRG_FIELD = "f_279569_";

    private static final String REAL_MEMBER = "field_44688";

    @AfterEach
    void reset() {
        ModByteProjection.resetForTest();
        MappingTables.resetForTest();
        System.clearProperty(ModByteProjection.SETTING_PROPERTY);
        System.clearProperty("unimute.mapsJar");
        System.clearProperty("unimute.mapsDir");
        restore("unimute.repoRoot", previousRepoRoot);
    }

    private String previousRepoRoot;

    private static void restore(String key, String previous) {
        if (previous == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, previous);
        }
    }

    @Test
    void aSrgFieldNameIsProjectedThroughTheSrgMemberTable(@TempDir Path directory) throws IOException {
        Path runtime = runtimeTable(directory);
        System.setProperty("unimute.mapsJar", packTables(directory).toString());

        // classpath（发行物）那条路必须真的读到成员名那一半：读不到就等于表没发。
        MappingTables.Resolution found = MappingTables.find("srg-intermediary-");
        assertTrue(found instanceof MappingTables.Resolution.Hit, "classpath 里必须取到 srg-intermediary：" + found);
        MappingTables.Found table = ((MappingTables.Resolution.Hit) found).found();
        assertEquals("classpath", table.source(), "表必须来自 classpath（发行物的形态），不是文件系统某个角落");
        assertTrue(
                table.text().contains(SRG_FIELD) && table.text().contains(REAL_MEMBER),
                "取到的那张表里必须有 f_279569_ → field_44688 这一行");

        ModProjectionTables.Assembled assembled = ModProjectionTables.assemble(runtime);
        assertEquals(
                2,
                assembled.projectionTables().size(),
                "装配必须给出两张投影表（mojmap→intermediary 与 srg→intermediary），"
                        + "只给一张时成员名那一半永远是空的");
        assertTrue(assembled.spelling().isPresent(), "拼写表（mojmap→srg）必须随装配一起找到，否则 desc-srg 那一格恒空");
        assertEquals(List.of(), assembled.notes(), "三张表都齐时不许有缺口行：" + assembled.notes());

        ModByteProjection.installTablesForTest(
                assembled.projectionTables(), assembled.spelling().orElseThrow());

        String projected = new String(
                ModByteProjection.project(fieldReference(SRG_FIELD), "com.example.ProbeSrg", "probe"),
                StandardCharsets.ISO_8859_1);
        assertTrue(
                projected.contains(REGISTRIES_INTERMEDIARY) && projected.contains(RESOURCE_KEY_INTERMEDIARY),
                "类名与描述符必须投成 intermediary（这一半此前就是对的）");
        assertTrue(
                projected.contains(REAL_MEMBER),
                "字段名必须按 srg-intermediary 表投成 " + REAL_MEMBER + "；留在 " + SRG_FIELD
                        + " 就是真机那条 NoSuchFieldError");
        assertFalse(
                projected.contains(SRG_FIELD),
                "投影后的字节里不许还有 SRG 字段名——它只在模组编译期有意义，运行期宿主里不存在");
    }

    @Test
    void aSrgFieldWithNoRowStaysOriginalAndIsRecordedAsAGap(@TempDir Path directory) throws IOException {
        // 表里只有 f_279569_ 那一行；字节码问的是另一个 SRG 名 ⇒ 必须原样保留 + 记缺口。
        String missing = "f_999999_";
        Path runtime = runtimeTable(directory);
        System.setProperty("unimute.mapsJar", packTables(directory).toString());

        ModProjectionTables.Assembled assembled = ModProjectionTables.assemble(runtime);
        ModByteProjection.installTablesForTest(
                assembled.projectionTables(), assembled.spelling().orElseThrow());

        String projected = new String(
                ModByteProjection.project(fieldReference(missing), "com.example.ProbeSrgMiss", "probe"),
                StandardCharsets.ISO_8859_1);
        assertTrue(projected.contains(missing), "表里没有这一行时名字保持原样（不编造映射）：" + missing);

        List<String> gaps = ModByteProjection.drainHostGaps();
        assertTrue(
                gaps.stream().anyMatch(line -> line.contains("SRG_PROJECTION_UNAVAILABLE") && line.contains(missing)),
                "查不到必须**显式记缺口**并进启动摘要——静默保留 SRG 名会在链接期变成 NoSuchFieldError，"
                        + "而那个报错指向模组：" + gaps);
    }

    /** 没有表时必须带码拒绝，不许静默给空：`find` 给带码空值，`require` 抛带码异常。 */
    @Test
    void aMissingTableIsRefusedWithACode(@TempDir Path directory) throws IOException {
        System.clearProperty("unimute.mapsJar");
        previousRepoRoot = System.getProperty("unimute.repoRoot");
        System.setProperty("unimute.mapsDir", directory.resolve("empty").toString());
        System.setProperty("unimute.repoRoot", directory.resolve("no-repo").toString());
        MappingTables.resetForTest();

        MappingTables.Resolution absent = MappingTables.find("srg-intermediary-");
        assertTrue(absent instanceof MappingTables.Resolution.Absent, "没有任何来源时必须回带码空值：" + absent);
        assertEquals(MappingTables.ABSENT_CODE, ((MappingTables.Resolution.Absent) absent).code());

        MappingTables.MissingTableException refused = assertThrows(
                MappingTables.MissingTableException.class,
                () -> MappingTables.require("srg-intermediary-"),
                "需要这张表才能继续的地方必须抛带码异常，而不是拿到空表继续跑");
        assertEquals(MappingTables.ABSENT_CODE, refused.code(), "异常自带的码必须就是登记的那个");
        assertEquals("none", MappingTables.source(), "一次都没读到表时来源必须是 none，不许假装读过");
    }

    /**
     * 启动行给的那张表（三列 official/mojmap/intermediary）——它由调用方按路径给出，
     * 不在 jar 里，这正是真机的形态（dist 根目录只有这一张）。
     */
    private static Path runtimeTable(Path directory) throws IOException {
        Path runtime = directory.resolve("official-mojmap-intermediary-aaaabbbb.tiny");
        Files.writeString(runtime, String.join("\n",
                "tiny\t2\t0\tofficial\tmojmap\tintermediary",
                "c\taaa\t" + REGISTRIES + "\t" + REGISTRIES_INTERMEDIARY,
                "c\taab\t" + RESOURCE_KEY + "\t" + RESOURCE_KEY_INTERMEDIARY,
                "\tf\tL" + RESOURCE_KEY + ";\ta\tCREATIVE_MODE_TAB\t" + REAL_MEMBER,
                ""));
        return runtime;
    }

    /**
     * 另外两张表按发行物的形态打成 jar：{@code META-INF/unimute/maps/*.tiny}。
     * 文件名按内容寻址，与随仓数据一致。
     */
    private static Path packTables(Path directory) throws IOException {
        Path jar = directory.resolve("unimute-maps-test.jar");
        try (OutputStream raw = Files.newOutputStream(jar);
                ZipOutputStream zip = new ZipOutputStream(raw)) {
            entry(zip, "srg-intermediary-ccccdddd.tiny", String.join("\n",
                    "tiny\t2\t0\tsrg\tintermediary",
                    "c\t" + SRG_REGISTRIES + "\t" + REGISTRIES_INTERMEDIARY,
                    "\tf\tL" + SRG_REGISTRIES + ";\t" + SRG_FIELD + "\t" + REAL_MEMBER,
                    ""));
            entry(zip, "mojmap-srg-eeeeffff.tiny", String.join("\n",
                    "tiny\t2\t0\tmojmap\tsrg",
                    "c\t" + RESOURCE_KEY + "\t" + SRG_REGISTRIES,
                    "\tf\tL" + RESOURCE_KEY + ";\tCREATIVE_MODE_TAB\t" + SRG_FIELD,
                    ""));
        }
        return jar;
    }

    private static void entry(ZipOutputStream zip, String name, String text) throws IOException {
        zip.putNextEntry(new ZipEntry("META-INF/unimute/maps/" + name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    /** 一个只有一处字段引用的类：{@code GETSTATIC Registries.<srgField> : LResourceKey;}。 */
    private static byte[] fieldReference(String srgFieldName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/example/Probe", null, "java/lang/Object", null);
        MethodVisitor method =
                writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "read", "()V", null, null);
        method.visitCode();
        method.visitFieldInsn(Opcodes.GETSTATIC, REGISTRIES, srgFieldName, "L" + RESOURCE_KEY + ";");
        method.visitInsn(Opcodes.POP);
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(1, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
