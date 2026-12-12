package dev.unimute.inject.at;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 摘要里的 {@code applied} 必须逐条等于日志里 {@code access-transform target=} 的行数。
 *
 * <p>为什么单独一个文件、并在意到「行数」这一层：r24 真机上 {@code applied=0} 与成批的
 * {@code access-transform target=} 同时存在，读日志的人（包括主导者）据此判断「应用阶段输入为空」，
 * 白白查错一轮。计数与证据行只要各写各的，就一定会再次分叉。
 */
class AccessTransformerAppliedCountTest {

    private static final String TARGET = "test/Counted";

    private static final String SOURCE = "probe.jar!META-INF/accesstransformer.cfg";

    @Test
    void appliedCounterEqualsTheNumberOfWitnessLines() {
        AccessTransformerProgram program = new AccessTransformerProgram(List.of(
                new AccessTransformerProgram.ResolvedRule(TARGET, AccessTransformerRule.Target.METHOD,
                        Set.of("m"), "(I)V", AccessTransformerRule.AccessLevel.PUBLIC,
                        AccessTransformerRule.FinalMode.KEEP, SOURCE, 7, "public test.Counted m(I)V")));

        String printed = capture(() -> {
            program.apply(TARGET, classWithPrivateMethod());
            program.apply(TARGET, classWithPrivateMethod());
        });

        long lines = printed.lines().filter(line -> line.startsWith("access-transform target=")).count();
        assertEquals(2, lines, "两处命中就该有两行证据: " + printed);
        assertEquals(lines, program.appliedCount(),
                "摘要里的 applied 必须逐条等于 access-transform target= 的行数，否则读的人会按它做错判断: "
                        + printed);
        assertTrue(program.summary().contains("applied sites=" + lines),
                "摘要行必须带着这个数，不能只在内部计数: " + program.summary());
    }

    @Test
    void alreadyWiderRequestsProduceSkippedLinesNotTargetLines() {
        AccessTransformerProgram program = new AccessTransformerProgram(List.of(
                new AccessTransformerProgram.ResolvedRule(TARGET, AccessTransformerRule.Target.METHOD,
                        Set.of("m"), "(I)V", AccessTransformerRule.AccessLevel.PRIVATE,
                        AccessTransformerRule.FinalMode.KEEP, SOURCE, 8, "private test.Counted m(I)V")));

        String printed = capture(() -> program.apply(TARGET, classWithPublicMethod()));

        assertEquals(0, printed.lines().filter(line -> line.startsWith("access-transform target=")).count(),
                "更窄的请求不许产出命中行: " + printed);
        assertTrue(printed.contains("access-transform skipped"), "更窄的请求要留下 skipped 行: " + printed);
        assertEquals(0, program.appliedCount(), "没改字节就不许计 applied: " + printed);
    }

    // ---- 施工 ----

    private static byte[] classWithPrivateMethod() {
        return classWith(Opcodes.ACC_PRIVATE);
    }

    private static byte[] classWithPublicMethod() {
        return classWith(Opcodes.ACC_PUBLIC);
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
