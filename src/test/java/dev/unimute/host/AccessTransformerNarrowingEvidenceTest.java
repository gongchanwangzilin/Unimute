package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 收窄型 AT 规则按名字匹配到同名重载时，必须当场产出一行可读的证据。
 *
 * <p><b>为什么这一行必须存在。</b>我们的 {@code Rule.descriptor} 现在是空的，规则只按名字匹配：同一个类里
 * 两个同名重载会被**一起**改可见性。对 {@code public}（放宽）无所谓——两条本来就都该公开；对
 * {@code private}/{@code protected}/{@code default}（收窄）就是缺陷：那条不该动的成员被我们改窄了，
 * 模组运行期撞 {@code IllegalAccessError}，报错指向模组。此前这件事只写在 javadoc 里，日志、台账、
 * 启动摘要一个字都没有——**「不确定时默认拒绝」的分支里，我们实际做的是静默**。
 *
 * <p>行落在哪：与 {@code access-transformers applied …} 同一处、同一批读者——AT 应用期的自证行，
 * 进启动日志，由执行器 harness 与看日志的人读。不新开通道。
 *
 * <p>入口是产品的 {@link AccessTransformers#apply}（宿主定义每个原版类时走的正是它）；规则表由
 * {@link AccessTransformers#ofIntermediaryRules} 给，形状与 {@code parse} 产出的一致
 * （成员名已是 intermediary、{@code descriptor} 为空）。
 */
class AccessTransformerNarrowingEvidenceTest {

    private static final String TARGET = "net/minecraft/class_1";

    @Test
    void narrowingRuleOnSameNameOverloadsPrintsWhichMembersItAlsoNarrowed() {
        AccessTransformers at = AccessTransformers.ofIntermediaryRules(Map.of(TARGET,
                List.of(new AccessTransformers.Rule("m", "", true, "private", "",
                        "private net.minecraft.class_1 m"))));

        byte[][] transformed = new byte[1][];
        String printed = captureOut(() -> transformed[0] = at.apply(TARGET, classWithOverloads()));

        // 判据的事实面：两个重载真的都被改窄了（这不是「方法没抛」，是字节里的 access 变了）。
        Map<String, Integer> access = accessOf(transformed[0]);
        assertEquals(Opcodes.ACC_PRIVATE, access.get("m()V") & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED
                | Opcodes.ACC_PRIVATE), "重载一被改成 private: " + access);
        assertEquals(Opcodes.ACC_PRIVATE, access.get("m(I)V") & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED
                | Opcodes.ACC_PRIVATE), "重载二也被一起改成 private —— 这正是要报出来的粗匹配: " + access);

        assertTrue(printed.contains("access-transformers narrowing-imprecise"),
                "该形态下必须产出证据行，实际打印: " + printed);
        assertTrue(printed.contains("rule=private net.minecraft.class_1 m"),
                "行里必须带规则原文，读的人才对得上是哪一条: " + printed);
        assertTrue(printed.contains("m()V") && printed.contains("m(I)V"),
                "行里必须列出被一起改掉的同名人，只写个数等于让人自己去数字节: " + printed);
        assertTrue(printed.contains("我们没做描述符精确化"),
                "归因必须写清是我们的匹配粒度，不是模组写错、也不是上游变了: " + printed);
        assertEquals(1, at.narrowingImpreciseCount(), "一次命中记一次，不多不少: " + printed);
    }

    @Test
    void relaxingRuleOnSameNameOverloadsIsNotReported() {
        AccessTransformers at = AccessTransformers.ofIntermediaryRules(Map.of(TARGET,
                List.of(new AccessTransformers.Rule("m", "", true, "public", "",
                        "public net.minecraft.class_1 m"))));

        String printed = captureOut(() -> at.apply(TARGET, classWithOverloads()));

        assertFalse(printed.contains("narrowing-imprecise"),
                "放宽同名重载不是缺陷（两条本来就该公开），报它会把证据面淹掉: " + printed);
        assertEquals(0, at.narrowingImpreciseCount(), "放宽不计这一档: " + printed);
    }

    @Test
    void narrowingRuleThatHitsOnlyOneMemberIsNotReported() {
        AccessTransformers at = AccessTransformers.ofIntermediaryRules(Map.of(TARGET,
                List.of(new AccessTransformers.Rule("m", "(I)V", true, "private", "",
                        "private net.minecraft.class_1 m_(I)V"))));

        String printed = captureOut(() -> at.apply(TARGET, classWithOverloads()));

        assertFalse(printed.contains("narrowing-imprecise"),
                "带描述符的规则是精确命中，只有一条成员被改，不该报: " + printed);
        assertEquals(0, at.narrowingImpreciseCount(), printed);
    }

    // ---------------------------------------------------------------- fixtures

    private static String captureOut(Runnable action) {
        PrintStream original = System.out;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (PrintStream capture = new PrintStream(buffer, true, StandardCharsets.UTF_8)) {
            System.setOut(capture);
            action.run();
        } finally {
            System.setOut(original);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }

    private static Map<String, Integer> accessOf(byte[] bytes) {
        Map<String, Integer> access = new java.util.TreeMap<>();
        new ClassReader(bytes).accept(new org.objectweb.asm.ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int flags, String name, String descriptor, String signature,
                    String[] exceptions) {
                access.put(name + descriptor, flags);
                return null;
            }
        }, 0);
        return access;
    }

    /** 两个同名重载（无参 / 一个 int）+ 一个不相干的方法，全部 public。 */
    private static byte[] classWithOverloads() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, TARGET, null, "java/lang/Object", null);
        method(writer, "m", "()V");
        method(writer, "m", "(I)V");
        method(writer, "other", "()V");
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void method(ClassWriter writer, String name, String descriptor) {
        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, name, descriptor, null, null);
        body.visitCode();
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 1);
        body.visitEnd();
    }
}
