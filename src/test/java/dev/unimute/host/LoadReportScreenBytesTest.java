package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.host.builtin.ModsScreenView;
import dev.unimute.host.builtin.ReportScreenView;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 两屏的屏幕类：**编译期就定型的字节**，覆盖的正是游戏会调的那三个成员。
 *
 * <p>这一条替代了原来「生成类的字节过写回校验」那版断言。为什么换掉：运行期生成需要
 * {@code org.objectweb.asm.ClassWriter}，而宿主加载器里根本没有 asm——真实事故是模组屏点击即
 * {@code NoClassDefFoundError: org/objectweb/asm/ClassWriter}。现在屏幕类是预编译进宿主 jar 的真类，
 * 所以这里读的是 classpath 上它自己的字节，断言「继承原版屏幕 + 覆盖那三个成员 + 没有分支」，
 * 与旧断言验的是同一组事实，只是来源从「我们现生成的字节」变成「我们编出来的字节」。
 *
 * <p>**JVM 真正加载它、玩家真的看见这一屏，只有实机启动能证**——这条用例不能替代那一步。
 */
class LoadReportScreenBytesTest {

    @Test
    void reportScreenExtendsVanillaScreenAndOverridesTheMembersTheGameCalls() {
        List<String> methods = classOf(ReportScreenView.class).methods();
        assertTrue(methods.contains("<init>(Lnet/minecraft/class_2561;)V"), methods.toString());
        assertTrue(methods.contains("method_25426()V"), methods.toString());
        assertTrue(methods.contains("method_25394(Lnet/minecraft/class_332;IIF)V"), methods.toString());
        assertTrue(methods.contains("method_25419()V"), methods.toString());
    }

    @Test
    void modsScreenExtendsVanillaScreenAndOverridesTheMembersTheGameCalls() {
        List<String> methods = classOf(ModsScreenView.class).methods();
        assertTrue(methods.contains("<init>(Lnet/minecraft/class_2561;)V"), methods.toString());
        assertTrue(methods.contains("method_25426()V"), methods.toString());
        assertTrue(methods.contains("method_25394(Lnet/minecraft/class_332;IIF)V"), methods.toString());
        assertTrue(methods.contains("method_25419()V"), methods.toString());
    }

    /** 两屏的渲染方法都必须是直线代码：转发一行，任何分支都说明有人又把逻辑塞回屏幕类里了。 */
    @Test
    void renderForwardersHaveNoBranches() {
        assertEquals(List.of(), classOf(ReportScreenView.class).branches(), "报告屏的渲染里出现了分支");
        assertEquals(List.of(), classOf(ModsScreenView.class).branches(), "模组屏的渲染里出现了分支");
    }

    /** 屏幕类自己的字节：从 classpath 读，读不到就是打包漏了这个类（那这一屏永远打不开）。 */
    private static Shape classOf(Class<?> view) {
        String resource = "/" + view.getName().replace('.', '/') + ".class";
        byte[] bytes;
        try (InputStream stream = LoadReportScreenBytesTest.class.getResourceAsStream(resource)) {
            if (stream == null) {
                throw new IllegalStateException("classpath 上没有 " + resource + "（预编译屏幕没打进宿主 jar）");
            }
            bytes = stream.readAllBytes();
        } catch (IOException unreadable) {
            throw new IllegalStateException("读不出 " + resource, unreadable);
        }
        List<String> methods = new ArrayList<>();
        List<String> branches = new ArrayList<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visit(
                    int version, int access, String name, String signature, String superName, String[] interfaces) {
                assertEquals("net/minecraft/class_437", superName, name + " 必须继承原版 Screen");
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
                    public void visitTableSwitchInsn(
                            int min, int max, org.objectweb.asm.Label dflt, org.objectweb.asm.Label... labels) {
                        branches.add(name + " → tableswitch");
                    }

                    @Override
                    public void visitLookupSwitchInsn(
                            org.objectweb.asm.Label dflt, int[] keys, org.objectweb.asm.Label[] labels) {
                        branches.add(name + " → lookupswitch");
                    }
                };
            }
        }, 0);
        return new Shape(methods, branches);
    }

    private record Shape(List<String> methods, List<String> branches) {}
}
