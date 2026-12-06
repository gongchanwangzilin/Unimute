package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * 静态成员补丁的装配自证行必须列出**哪几个类**、由**哪份补丁**负责，不能只给个数。
 *
 * <p><b>为什么要这条。</b>{@code StaticMemberPatch.targets()} 此前零引用，而 {@code install} 只印
 * {@code targets=N}：读日志的人知道「这次要补两个类」，却不知道是哪两个，也不知道哪份补丁在负责它们——
 * 而「补的是哪些原版类」正是这一层唯一能出事的地方（补到原版已有的成员 = 重复成员 = {@code ClassFormatError}）。
 * 现在 {@code targets()} 的读者是 {@code install} 的那一行。
 *
 * <p>0 条也要打：{@code targets=0} 与「装配点根本没被调用」在日志里必须分得开。
 */
class StaticMemberPatchTargetsEvidenceTest {

    @AfterEach
    void resetInstalledTable() {
        // 静态表跨用例共享：不清空会让后面的用例读到这一条装的补丁（也会让 HostClassLoader 的行为变）。
        StaticMemberPatch.install(List.of());
    }

    @Test
    void theAssemblyLineNamesEveryPatchedClassAndItsPatch() {
        String printed = captureOut(() -> StaticMemberPatch.install(List.of(new FakePatch())));

        assertTrue(printed.contains("static-member-patches targets=2"),
                "两个目标类必须报 2: " + printed);
        assertTrue(printed.contains("list="), "必须列出是哪几个类: " + printed);
        assertTrue(printed.contains("net/minecraft/class_a@" + FakePatch.class.getName()),
                "每个目标类都要带负责它的补丁类名: " + printed);
        assertTrue(printed.contains("net/minecraft/class_b@" + FakePatch.class.getName()),
                "第二个目标类同样要点名: " + printed);
        int first = printed.indexOf("net/minecraft/class_a");
        int second = printed.indexOf("net/minecraft/class_b");
        assertTrue(first < second, "清单按内部名排序（确定性），实际: " + printed);
        assertEquals(List.of("net/minecraft/class_a", "net/minecraft/class_b"), StaticMemberPatch.targets(),
                "targets() 是这张表的唯一真值，顺序即日志里的顺序");
    }

    @Test
    void anEmptyTableStillPrintsItsOwnZeroLine() {
        String printed = captureOut(() -> StaticMemberPatch.install(List.of()));

        assertTrue(printed.contains("static-member-patches targets=0"), "0 也必须报: " + printed);
        assertTrue(printed.contains("没有装配任何静态成员补丁"),
                "0 条要带一句人话，否则与「装配点没被调用」分不开: " + printed);
        assertTrue(!printed.contains("list="), "0 条时没有 list 可列，别印空 list= : " + printed);
    }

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

    /** 一份只为验装配自证行的补丁：不改字节（{@code apply} 不在本用例的判据面里）。 */
    private static final class FakePatch implements StaticMemberPatch {

        @Override
        public Set<String> targetClasses() {
            return Set.of("net/minecraft/class_b", "net/minecraft/class_a");
        }

        @Override
        public byte[] patch(String internalName, byte[] original) {
            return original;
        }
    }
}
