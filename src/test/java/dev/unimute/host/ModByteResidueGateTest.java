package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.host.WrittenBytecodeVerification.WrittenBytecodeInvalid;
import dev.unimute.preflight.host.HostNameMappings;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 模组字节残留门的三分判决，**走产品实际走的那条路**（{@link ModByteProjection#project}）：
 *
 * <ul>
 *   <li>没有残留 → 放行，一行都不记；</li>
 *   <li>有残留、表里没有这一行 → 记能力缺口，继续加载，**不拒**；</li>
 *   <li>有残留、表里明明有映射 → 拒，带类名、成员位置、残留名与字节位置。</li>
 * </ul>
 *
 * <p>三件事各给一条正例与一条反例。只做一个方向是本项目反复出现的假绿：判据恒真与判据恒假在
 * 「只测一边」时长得一模一样。
 */
class ModByteResidueGateTest {

    private static final String MOJMAP_KEY = "net/minecraft/resources/ResourceKey";

    private static final String INTERMEDIARY_KEY = "net/minecraft/class_5321";

    /** 链式第二跳的目标：只在这一条用例里存在，用来让「表里有映射却没替换」真的出现。 */
    private static final String INTERMEDIARY_SECOND_HOP = "net/minecraft/class_9999";

    /** SRG 类名：只有 {@code srg → intermediary} 那张表认识它。 */
    private static final String SRG_KEY = "net/minecraft/src/C_2960_";

    private static final String MOD_ID = "probe";

    @BeforeEach
    @AfterEach
    void reset() {
        ModByteProjection.resetForTest();
        ModByteProjection.resetGaps();
        ModByteProjection.drainHostGaps();
    }

    // ---- 结局一：没有残留 → 放行，不记任何东西 ----

    @Test
    void aCleanProjectedClassIsPassedWithoutAnyRecord() {
        ModByteProjection.installTableForTest(table("c\tacp\t" + MOJMAP_KEY + "\t" + INTERMEDIARY_KEY));

        // Fabric 形态：字节里本来就是 intermediary 名，投影不需要改任何东西。
        byte[] projected = assertDoesNotThrow(
                () -> ModByteProjection.project(classReferencing(INTERMEDIARY_KEY), "com.example.Clean", MOD_ID),
                "没有残留的字节必须放行");

        assertTrue(new String(projected, java.nio.charset.StandardCharsets.ISO_8859_1)
                        .contains("L" + INTERMEDIARY_KEY + ";"),
                "放行的是投影后的那份字节（描述符里是 intermediary 名）");
        assertEquals(List.of(), ModByteProjection.takeGaps(), "没有残留就不该记缺口");
        assertEquals(List.of(), ModByteProjection.drainHostGaps(), "没有残留就不该记宿主缺口");
    }

    @Test
    void aResidueIsNotPassedSilently() {
        ModByteProjection.installTableForTest(twoHopTable());

        assertThrows(
                WrittenBytecodeInvalid.class,
                () -> ModByteProjection.project(classReferencing(MOJMAP_KEY), "com.example.NotSilent", MOD_ID),
                "字节里有表里明明有映射的残留名时必须拒，而不是当没事发生");
    }

    // ---- 结局三：表里有映射却没替换 → 拒，带证据 ----

    @Test
    void aMappedResidueIsRefusedWithClassMemberAndByteOffset() {
        // 两跳表：ResourceKey → class_5321（投影确实换了），class_5321 → class_9999（表说还得再换）。
        // 于是输出里留下 class_5321，而表里明明有它的映射——这正是「该换没换」在字节层面的形态。
        ModByteProjection.installTableForTest(twoHopTable());

        WrittenBytecodeInvalid refused = assertThrows(
                WrittenBytecodeInvalid.class,
                () -> ModByteProjection.project(classReferencing(MOJMAP_KEY), "com.example.TwoHop", MOD_ID));

        assertEquals(
                HostFailure.WRITTEN_BYTECODE_INVALID,
                refused.code(),
                "拒绝码必须是登记过的那个（归 LOADER_DEFECT / WRITTEN_BYTECODE_INVALID），不许写第二份字面量");
        assertTrue(
                refused.subject().contains("com.example.TwoHop"),
                "证据里必须点名是哪一份模组字节：" + refused.subject());
        assertTrue(
                refused.detail().contains("字段 field 的描述符"),
                "证据里必须点名成员位置（哪个字段/方法里的引用）：" + refused.detail());
        assertTrue(
                refused.detail().contains(INTERMEDIARY_KEY),
                "证据里必须写出残留的那个名字：" + refused.detail());
        assertTrue(
                refused.detail().contains(INTERMEDIARY_SECOND_HOP),
                "证据里必须写出表说它该换成什么：" + refused.detail());
        assertTrue(
                refused.detail().contains("字节位置="),
                "证据里必须给出名字在类文件里的字节位置：" + refused.detail());
        assertFalse(
                refused.detail().contains("字节位置=未定位"),
                "名字就在这份字节里，位置必须真的算出来，不许报「未定位」蒙混：" + refused.detail());
    }

    @Test
    void theGateRefusesAnUnprojectedMappedNameWithEvidence() {
        // 主形态：字节还没投影，直接带着表里认识的官方名进来。产品路径上投影器会把它换掉，
        // 所以这条只能直接问门——它证明的是「门本身在这一形态上真的拒」，与上面那条产品路径互补。
        byte[] raw = classReferencing(MOJMAP_KEY);
        List<ModByteResidueGate.Gap> gaps = new ArrayList<>();

        WrittenBytecodeInvalid refused = assertThrows(
                WrittenBytecodeInvalid.class,
                () -> ModByteResidueGate.requireNoResidue("com.example.Raw", MOD_ID, raw, mapping(
                        MOJMAP_KEY, new ModByteResidueGate.Standing.Mapped(INTERMEDIARY_KEY)), gaps::add));

        assertEquals(HostFailure.WRITTEN_BYTECODE_INVALID, refused.code());
        assertTrue(refused.detail().contains("字段 field 的描述符"), refused.detail());
        assertTrue(refused.detail().contains(INTERMEDIARY_KEY), refused.detail());
        assertTrue(refused.detail().contains("字节位置="), refused.detail());
        assertEquals(List.of(), gaps, "有映射的残留是缺陷，不是缺口：不许同时记进缺口台账");
    }

    // ---- 结局二：表里没有这一行 → 记缺口，继续加载，不许拒 ----

    @Test
    void anUncoveredSrgResidueIsRecordedAsAGapAndLoadingContinues() {
        // 只有 mojmap 表：它结构化地不认识 SRG 类名，而 srg → intermediary 那张表这次没装上。
        ModByteProjection.installTableForTest(table("c\tacp\t" + MOJMAP_KEY + "\t" + INTERMEDIARY_KEY));

        assertDoesNotThrow(
                () -> ModByteProjection.project(classReferencing(SRG_KEY), "com.example.Uncovered", MOD_ID),
                "表里没这一行是我们的债，不是拒绝的理由——拒了就是误杀正常模组");

        List<HostRunner.Gap> gaps = ModByteProjection.takeGaps();
        assertEquals(1, gaps.size(), "同一处残留只记一条缺口：" + gaps);
        HostRunner.Gap gap = gaps.get(0);
        assertEquals(ModByteProjection.MOD_CLASS_NOT_PROJECTED, gap.code(), "缺口必须带登记过的码");
        assertEquals(MOD_ID, gap.modId());
        assertTrue(gap.declaration().contains(SRG_KEY), "缺口行必须写出是哪个名字没投过去：" + gap.declaration());
        assertTrue(
                gap.declaration().contains("tables=1"),
                "缺口行必须带上判据的实际值（几张表），否则「目标真的没有」与「我们没取到」分不开："
                        + gap.declaration());
        assertTrue(
                gap.declaration().contains("index-aliases="),
                "缺口行必须带上别名表规模，理由同上：" + gap.declaration());
    }

    @Test
    void theSameSrgResidueIsNotGappedOnceItsTableIsInstalled(@TempDir Path directory) throws IOException {
        // 装了 srg → intermediary 投影表之后，同一个名字就该被换掉：不残留、不记缺口。
        Path tiny = directory.resolve("srg.tiny");
        Files.writeString(tiny, "tiny\t2\t0\tsrg\tintermediary\n" + "c\t" + SRG_KEY + "\t" + INTERMEDIARY_KEY + "\n");
        String previous = System.getProperty(ModByteProjection.SETTING_PROPERTY);
        System.setProperty(ModByteProjection.SETTING_PROPERTY, tiny.toString());
        try {
            ModByteProjection.resetForTest();

            byte[] projected = assertDoesNotThrow(
                    () -> ModByteProjection.project(classReferencing(SRG_KEY), "com.example.SrgCovered", MOD_ID));

            String descriptors = new String(projected, java.nio.charset.StandardCharsets.ISO_8859_1);
            assertTrue(descriptors.contains("L" + INTERMEDIARY_KEY + ";"), "装了表就必须换掉：" + descriptors);
            assertFalse(descriptors.contains(SRG_KEY), "换掉之后不许再留下 SRG 名：" + descriptors);
            assertEquals(List.of(), ModByteProjection.takeGaps(), "表里有这一行就不是缺口了");
        } finally {
            if (previous == null) {
                System.clearProperty(ModByteProjection.SETTING_PROPERTY);
            } else {
                System.setProperty(ModByteProjection.SETTING_PROPERTY, previous);
            }
        }
    }

    @Test
    void aResidueTheTableDoesNotCoverIsNeverRefused() {
        // 结局三的反例：同一份字节、同一处位置，只把「表里有没有」换成「没有」，结局必须从拒绝变成缺口。
        byte[] raw = classReferencing(SRG_KEY);
        List<ModByteResidueGate.Gap> gaps = new ArrayList<>();

        assertDoesNotThrow(() -> ModByteResidueGate.requireNoResidue("com.example.NotCovered", MOD_ID, raw,
                mapping(SRG_KEY, new ModByteResidueGate.Standing.Uncovered("表里没有这一行（test tables=1 rows=0）")),
                gaps::add));
        assertEquals(1, gaps.size(), "没覆盖到的残留要交出去记缺口：" + gaps);
        assertEquals(SRG_KEY, gaps.get(0).name());
        assertTrue(gaps.get(0).detail().contains("test tables=1 rows=0"), "判据的实际值要原样带进缺口行");
    }

    // ---- 夹具 ----

    private static HostNameMappings table(String... classRows) {
        // 三列头：官方名（混淆）在 ns0，mojmap 在 ns1，intermediary 在 ns2。两列头会让 ns0 变成 mojmap，
        // 于是 pair("mojmap","intermediary") 的键落在行首那一格，投影一个都查不中——夹具写错会伪装成「门不拦」。
        StringBuilder tiny = new StringBuilder("tiny\t2\t0\tofficial\tmojmap\tintermediary\n");
        for (String row : classRows) {
            tiny.append(row).append('\n');
        }
        return HostNameMappings.fromTinyV2AllPairs(tiny.toString(), "residue-gate-test")
                .pair("mojmap", "intermediary")
                .orElseThrow(() -> new IllegalStateException("夹具表里没有 mojmap → intermediary 这一对"));
    }

    /** 两跳表：第一行让投影把官方名换成 intermediary，第二行又说那个 intermediary 名还得再换。 */
    private static HostNameMappings twoHopTable() {
        return table(
                "c\tacp\t" + MOJMAP_KEY + "\t" + INTERMEDIARY_KEY,
                "c\tbdq\t" + INTERMEDIARY_KEY + "\t" + INTERMEDIARY_SECOND_HOP);
    }

    private static ModByteResidueGate.Naming mapping(String name, ModByteResidueGate.Standing standing) {
        return new ModByteResidueGate.Naming() {

            @Override
            public ModByteResidueGate.Standing standingOf(String internalName) {
                return name.equals(internalName) ? standing : new ModByteResidueGate.Standing.Neither();
            }

            @Override
            public String describe() {
                return "test tables=1 classes=1";
            }
        };
    }

    /** 一个最小的类：只有一个字段，描述符里引用给定的类名（投影/门的判据都看得到这个位置）。 */
    private static byte[] classReferencing(String referencedInternalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/example/Probe", null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PUBLIC, "field", "L" + referencedInternalName + ";", null, null)
                .visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
