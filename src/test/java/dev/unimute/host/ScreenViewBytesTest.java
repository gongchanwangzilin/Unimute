package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
 * Mods 屏的屏幕类：**编译期就定型的字节**，覆盖的正是游戏会调的那四个成员。
 *
 * <p>为什么只剩 Mods 屏：那个独立的「本次加载放弃了什么」报告屏已经删了（游戏本体上的改动能不加就不加，
 * 报告只有启动摘要、{@code unimute-report.json}、Mods 屏三处出口）。本类替代原来的
 * {@code LoadReportScreenBytesTest}——那个文件的名字与被检对象都不在了，留着会让人去找一个不存在的屏。
 *
 * <p>为什么必须是预编译字节：运行期生成需要 {@code org.objectweb.asm.ClassWriter}，而宿主加载器里没有 asm
 * ——真实事故是模组屏点击即 {@code NoClassDefFoundError: org/objectweb/asm/ClassWriter}。
 * 现在屏幕类是预编译进宿主 jar 的真类，所以这里读的是 classpath 上它自己的字节。
 *
 * <p>**JVM 真正加载它、玩家真的看见这一屏，只有实机启动能证**——这条用例不替代那一步。
 */
class ScreenViewBytesTest {

    @Test
    void modsScreenExtendsVanillaScreenAndOverridesTheMembersTheGameCalls() {
        List<String> methods = classOf("dev/unimute/host/builtin/ModsScreenView").methods();
        assertTrue(methods.contains("<init>(Lnet/minecraft/class_2561;)V"), methods.toString());
        assertTrue(methods.contains("method_25426()V"), methods.toString());
        assertTrue(methods.contains("method_25394(Lnet/minecraft/class_332;IIF)V"), methods.toString());
        assertTrue(methods.contains("method_25419()V"), methods.toString());
    }

    /** 渲染方法必须是直线代码：转发一行，任何分支都说明有人又把逻辑塞回屏幕类里了。 */
    @Test
    void renderForwarderHasNoBranches() {
        assertEquals(List.of(), classOf("dev/unimute/host/builtin/ModsScreenView").branches(), "模组屏的渲染里出现了分支");
    }

    /** 屏幕类自己的字节：从 classpath 读，读不到就是打包漏了这个类（那这一屏永远打不开）。 */
    /**
     * 按**内部名**读字节，不拿类字面量。
     *
     * <p>为什么不是 {@code classOf(ModsScreenView.class)}：类字面量会让 JVM 真的去加载它，于是测试运行期
     * 必须先有它整条父链——{@code net.minecraft.class_437}、以及那之上的 brigadier / authlib。给测试
     * classpath 补游戏库是一条走不完的路（补了 brigadier 又要 authlib），而且补进去之后，靠夹具构造
     * `class_364` 的用例会改去解析真类型，把「夹具」验成「真环境」。
     *
     * <p>本用例问的是**字节长什么样**，不是「它能不能被加载」——后者只有实机启动能证。
     */
    private static Shape classOf(String internalName) {
        String resource = "/" + internalName + ".class";
        byte[] bytes;
        try (InputStream stream = ScreenViewBytesTest.class.getResourceAsStream(resource)) {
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
