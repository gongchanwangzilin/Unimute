package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.host.ModProjectionTables;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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
 * 成员名索引 {@code srgMethods/srgFields} 因此恒空，{@code isSrgName(entry.name())} 对每一行都为假。
 *
 * <p>所以这两条用例钉的是「成套装配」这件事本身：只装一张表时第一方（正例）会红在
 * {@code f_279569_} 还留在字节里；而反例钉的是另一半——查不到时**不许静默**留下 SRG 名。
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
        System.clearProperty(ModByteProjection.SETTING_PROPERTY);
    }

    @Test
    void aSrgFieldNameIsProjectedThroughTheSrgMemberTable(@TempDir Path directory) throws IOException {
        Path runtime = tables(directory);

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
                "类名与描述符必须投成 intermediary（这一半此前就是对的）：" + projected.length());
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
        Path runtime = tables(directory);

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

    /**
     * 三张表：启动行给的那张（三列 official/mojmap/intermediary）、成员名表（srg→intermediary）、
     * 拼写表（mojmap→srg）。文件名按内容寻址，和随仓数据同一形态。
     */
    private static Path tables(Path directory) throws IOException {
        Path runtime = directory.resolve("official-mojmap-intermediary-aaaabbbb.tiny");
        Files.writeString(runtime, String.join("\n",
                "tiny\t2\t0\tofficial\tmojmap\tintermediary",
                "c\taaa\t" + REGISTRIES + "\t" + REGISTRIES_INTERMEDIARY,
                "c\taab\t" + RESOURCE_KEY + "\t" + RESOURCE_KEY_INTERMEDIARY,
                "\tf\tL" + RESOURCE_KEY + ";\ta\tCREATIVE_MODE_TAB\t" + REAL_MEMBER,
                ""));
        Files.writeString(directory.resolve("srg-intermediary-ccccdddd.tiny"), String.join("\n",
                "tiny\t2\t0\tsrg\tintermediary",
                "c\t" + SRG_REGISTRIES + "\t" + REGISTRIES_INTERMEDIARY,
                "\tf\tL" + SRG_REGISTRIES + ";\t" + SRG_FIELD + "\t" + REAL_MEMBER,
                ""));
        Files.writeString(directory.resolve("mojmap-srg-eeeeffff.tiny"), String.join("\n",
                "tiny\t2\t0\tmojmap\tsrg",
                "c\t" + RESOURCE_KEY + "\t" + SRG_REGISTRIES,
                "\tf\tL" + RESOURCE_KEY + ";\tCREATIVE_MODE_TAB\t" + SRG_FIELD,
                ""));
        return runtime;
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
