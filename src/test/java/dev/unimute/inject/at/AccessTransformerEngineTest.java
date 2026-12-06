package dev.unimute.inject.at;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.host.AccessTransformerResolver;
import dev.unimute.preflight.host.HostNameMappings;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Access Transformer 的四条验收面：放宽、坏行拒绝、目标缺席记缺口、白名单外逐字节不变。
 *
 * <p>判据都落在<b>字节</b>与<b>行</b>上：不看方法抛没抛、不看日志里有没有那句「成功」。
 * 真机上模组撞的是 {@code IllegalAccessError}，只有 access 位真的变了才算过。
 */
class AccessTransformerEngineTest {

    private static final String TARGET = "test/Owner";

    private static final String SOURCE = "probe.jar!META-INF/accesstransformer.cfg";

    @Test
    void wideningPrivateMethodToPublicSetsPublicAndClearsPrivate() {
        AccessTransformerProgram program = new AccessTransformerProgram(List.of(
                new AccessTransformerProgram.ResolvedRule(TARGET, AccessTransformerRule.Target.METHOD,
                        Set.of("m"), "(I)V", AccessTransformerRule.AccessLevel.PUBLIC,
                        AccessTransformerRule.FinalMode.KEEP, SOURCE, 7, "public test.Owner m(I)V")));

        byte[] transformed = applyCaptured(program, TARGET, classWithPrivateMethod());

        int access = methodAccess(transformed, "m", "(I)V");
        assertTrue((access & Opcodes.ACC_PUBLIC) != 0, "ACC_PUBLIC 必须置位，实际 access=" + access);
        assertEquals(0, access & Opcodes.ACC_PRIVATE, "原私有位必须清除，实际 access=" + access);
        assertNotEquals(0, access & Opcodes.ACC_SYNTHETIC, "其它位不许被顺手清掉，实际 access=" + access);
        assertEquals(1, program.appliedCount(), "一次命中记一次");
    }

    @Test
    void everyHitPrintsTheSameWitnessLineShape() {
        AccessTransformerProgram program = new AccessTransformerProgram(List.of(
                new AccessTransformerProgram.ResolvedRule(TARGET, AccessTransformerRule.Target.METHOD,
                        Set.of("m"), "(I)V", AccessTransformerRule.AccessLevel.PUBLIC,
                        AccessTransformerRule.FinalMode.KEEP, SOURCE, 7, "public test.Owner m(I)V")));

        String printed = capture(() -> program.apply(TARGET, classWithPrivateMethod()));

        assertTrue(printed.contains("access-transform target=" + TARGET + " member=m(I)V from=private to=public"),
                "自证行必须能指回类、成员、旧/新访问级别，实际: " + printed);
        assertTrue(printed.contains("source=" + SOURCE + ":7"), "自证行必须能指回来源与 cfg 行号，实际: " + printed);
    }

    @Test
    void finalSuffixIsOnlyAppliedWhenTheRuleAsksForIt() {
        AccessTransformerProgram program = new AccessTransformerProgram(List.of(
                new AccessTransformerProgram.ResolvedRule(TARGET, AccessTransformerRule.Target.METHOD,
                        Set.of("m"), "(I)V", AccessTransformerRule.AccessLevel.PUBLIC,
                        AccessTransformerRule.FinalMode.REMOVE, SOURCE, 8, "public-f test.Owner m(I)V")));

        byte[] transformed = applyCaptured(program, TARGET, classWithPrivateFinalMethod());

        int access = methodAccess(transformed, "m", "(I)V");
        assertEquals(0, access & Opcodes.ACC_FINAL, "public-f 必须同时去掉 final，实际 access=" + access);
        assertTrue((access & Opcodes.ACC_PUBLIC) != 0, "同时放宽可见性，实际 access=" + access);
    }

    @Test
    void malformedLineIsRejectedAsModuleDefectWithOriginalText() {
        AccessTransformerParser.Parsed parsed = AccessTransformerParser.parse(String.join("\n",
                "# 注释行与空行要跳过",
                "",
                "public",
                "public test.Owner m(I)V"), SOURCE);

        assertEquals(1, parsed.rules().size(), "成形的行照常进规则表: " + parsed.rules());
        assertEquals(1, parsed.defects().size(), "只有一段的行必须被拒绝");
        AccessTransformerParser.Defect defect = parsed.defects().get(0);
        assertEquals("MOD_DEFECT", AccessTransformerParser.Defect.CODE, "语法错归模组缺陷");
        assertTrue(defect.report().contains("raw=\"public\""), "拒绝行必须贴出原文: " + defect.report());
        assertEquals(3, defect.line(), "行号要指回原文位置");
    }

    @Test
    void absentTargetClassRecordsNamedGapAndKeepsTheRestOfTheRules() throws Exception {
        AccessTransformerResolver resolver = new AccessTransformerResolver(
                List.of(mojmapTable(), srgTable()), Set.of("net/minecraft/class_1799"));
        AccessTransformerParser.Parsed parsed = AccessTransformerParser.parse(String.join("\n",
                "public net.minecraft.world.item.ItemStack m_1_(I)V",
                "public net.minecraft.world.item.Nonexistent f_9_"), SOURCE);

        AccessTransformerEngine.Resolution resolution = AccessTransformerEngine.resolve(parsed.rules(), resolver);

        assertEquals(1, resolution.rules().size(), "存在的那条规则必须继续落地: " + resolution.rules());
        assertEquals("net/minecraft/class_1799", resolution.rules().get(0).target());
        assertEquals(1, resolution.gaps().size(), "缺一条目标类要记一条具名缺口");
        AccessTransformerProgram.Gap gap = resolution.gaps().get(0);
        assertEquals(AccessTransformerCodes.TARGET_ABSENT, gap.code(), "缺口码必须是具名的新码");
        assertTrue(gap.detail().contains("Nonexistent"), "缺口要指回原文，实际: " + gap.detail());
    }

    @Test
    void appliedCounterEqualsTheNumberOfWitnessLines() {
        AccessTransformerProgram program = new AccessTransformerProgram(List.of(
                new AccessTransformerProgram.ResolvedRule(TARGET, AccessTransformerRule.Target.METHOD,
                        Set.of("m"), "(I)V", AccessTransformerRule.AccessLevel.PUBLIC,
                        AccessTransformerRule.FinalMode.KEEP, SOURCE, 7, "public test.Owner m(I)V")));

        String printed = capture(() -> {
            program.apply(TARGET, classWithPrivateMethod());
            program.apply(TARGET, classWithPrivateMethod());
        });

        long lines = printed.lines().filter(line -> line.startsWith("access-transform target=")).count();
        assertEquals(2, lines, "两处命中就该有两行证据: " + printed);
        assertEquals(lines, program.appliedCount(),
                "摘要里的 applied 必须逐条等于 access-transform target= 的行数，否则读的人会按它做错判断: "
                        + printed);
        assertTrue(program.summary().contains("applied sites=" + lines), program.summary());
    }

    @Test
    void classOutsideTheWhitelistIsByteIdentical() {
        AccessTransformerProgram program = new AccessTransformerProgram(List.of(
                new AccessTransformerProgram.ResolvedRule(TARGET, AccessTransformerRule.Target.METHOD,
                        Set.of("m"), "(I)V", AccessTransformerRule.AccessLevel.PUBLIC,
                        AccessTransformerRule.FinalMode.KEEP, SOURCE, 7, "public test.Owner m(I)V")));
        byte[] unrelated = classWithPrivateMethod();

        String printed = capture(() -> {
            byte[] returned = program.apply("test/Other", unrelated);
            assertSame(unrelated, returned, "没有规则的类必须原样返回同一个数组，不许复制或改写");
        });
        assertFalse(printed.contains("access-transform target="), "没有规则就不该有命中行: " + printed);
        assertEquals(0, program.appliedCount(), "else 分支不该计数");
    }

    // ---- 施工 ----

    private static byte[] applyCaptured(AccessTransformerProgram program, String internalName, byte[] bytes) {
        byte[][] holder = new byte[1][];
        capture(() -> holder[0] = program.apply(internalName, bytes));
        return holder[0];
    }

    private static int methodAccess(byte[] bytes, String name, String descriptor) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        for (MethodNode method : node.methods) {
            if (method.name.equals(name) && method.desc.equals(descriptor)) {
                return method.access;
            }
        }
        throw new AssertionError("变换后字节里找不到方法 " + name + descriptor);
    }

    private static byte[] classWithPrivateMethod() {
        return classWith(Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC);
    }

    private static byte[] classWithPrivateFinalMethod() {
        return classWith(Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL | Opcodes.ACC_SYNTHETIC);
    }

    private static byte[] classWith(int methodAccess) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, TARGET, null, "java/lang/Object", null);
        var method = writer.visitMethod(methodAccess, "m", "(I)V", null, null);
        method.visitCode();
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 2);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static HostNameMappings srgTable() {
        String text = String.join("\n",
                "tiny\t2\t0\tsrg\tintermediary",
                "c\tnet/minecraft/src/C_1_\tnet/minecraft/class_1799",
                "\tm\t(I)V\tm_1_\tmethod_1");
        return HostNameMappings.fromTinyV2("intermediary", text, "test-srg");
    }

    private static HostNameMappings mojmapTable() {
        String text = String.join("\n",
                "tiny\t2\t0\tmojmap\tintermediary",
                "c\tnet/minecraft/world/item/ItemStack\tnet/minecraft/class_1799",
                "\tm\t(I)V\tgetItem\tmethod_1",
                "\tf\tI\tcount\tfield_1");
        return HostNameMappings.fromTinyV2("intermediary", text, "test-mojmap");
    }

    private static String capture(Runnable work) {
        PrintStream original = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
            work.run();
        } finally {
            System.setOut(original);
        }
        return captured.toString(StandardCharsets.UTF_8);
    }
}
