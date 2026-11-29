package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.host.builtin.LoadReportScreen;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 我们生成的「加载报告」屏幕类：过写回校验，且覆盖的正是游戏会调的那三个成员。
 *
 * <p>这几条能在不起游戏的情况下验：{@link WrittenBytecodeVerification} 是 {@code define} 之前的那道闸门，
 * 生成的方法名与描述符来自 1.20.1 的映射表。**JVM 真正加载它、玩家真的看见这一屏，只有实机启动能证。**
 */
class LoadReportScreenBytesTest {

    @Test
    void generatedScreenPassesTheSameWriteBackGateThatDefineRuns() {
        for (int page : new int[] {0, 7, 1234}) {
            WrittenBytecodeVerification.requireValid(
                    "dev.unimute.host.builtin.generated.LoadReportPage" + page, LoadReportScreen.bytes(page));
        }
    }

    @Test
    void generatedScreenOverridesTheMembersTheGameCallsAndHasNoBranches() {
        ClassReader reader = new ClassReader(LoadReportScreen.bytes(2));
        List<String> methods = new ArrayList<>();
        List<String> branches = new ArrayList<>();
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visit(
                    int version, int access, String name, String signature, String superName, String[] interfaces) {
                assertEquals("net/minecraft/class_437", superName, "生成的屏幕必须继承原版 Screen");
            }

            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                methods.add(name + descriptor);
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitJumpInsn(int opcode, org.objectweb.asm.Label label) {
                        branches.add(name + " → opcode " + opcode);
                    }

                    @Override
                    public void visitTableSwitchInsn(int min, int max, org.objectweb.asm.Label dflt, org.objectweb.asm.Label... labels) {
                        branches.add(name + " → tableswitch");
                    }

                    @Override
                    public void visitLookupSwitchInsn(org.objectweb.asm.Label dflt, int[] keys, org.objectweb.asm.Label[] labels) {
                        branches.add(name + " → lookupswitch");
                    }
                };
            }
        }, 0);
        assertTrue(methods.contains("method_25426()V"), methods.toString());
        assertTrue(methods.contains("method_47413(Lnet/minecraft/class_332;IIF)V"), methods.toString());
        assertTrue(methods.contains("method_25419()V"), methods.toString());
        assertTrue(methods.contains("<init>(Lnet/minecraft/class_2561;)V"), methods.toString());
        assertEquals(List.of(), branches, "生成的方法必须全是直线代码，否则缺栈帧表会在校验期挂掉");
    }
}
