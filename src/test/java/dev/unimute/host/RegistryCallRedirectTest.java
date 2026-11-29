package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 注册调用的包装式拦截：**只改三者全匹配的那一条**，栈形不变，其余原样透传。
 *
 * <p>为什么不许放宽判据：同名同描述符的私有助手是这个仓库反复踩过的形态（`class_634` 那组证据）；
 * 按名字前缀或模糊匹配去改，会把别的方法也改成我们的入口，而那种错只在运行期露头。
 */
class RegistryCallRedirectTest {

    private static final String TARGET_OWNER = "fixture/Registrations";

    @Test
    void matchingCallIsRedirectedToTheWrapper() {
        byte[] rewritten = RegistryCallRedirect.rewrite(classCalling(
                Opcodes.INVOKESTATIC,
                RegistryCallRedirect.VANILLA_REGISTER_OWNER,
                RegistryCallRedirect.VANILLA_REGISTER_NAME,
                RegistryCallRedirect.VANILLA_REGISTER_DESCRIPTOR));

        List<String> calls = callsOf(rewritten);
        assertEquals(List.of("INVOKESTATIC dev/unimute/host/HostBridge.method_10230"
                + "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"), calls);
    }

    @Test
    void sameNameDifferentDescriptorIsLeftAlone() {
        String otherDescriptor = "(Lnet/minecraft/class_2378;Ljava/lang/String;Ljava/lang/Object;)Ljava/lang/Object;";
        byte[] rewritten = RegistryCallRedirect.rewrite(classCalling(
                Opcodes.INVOKESTATIC,
                RegistryCallRedirect.VANILLA_REGISTER_OWNER,
                RegistryCallRedirect.VANILLA_REGISTER_NAME,
                otherDescriptor));

        List<String> calls = callsOf(rewritten);
        assertEquals(List.of("INVOKESTATIC net/minecraft/class_2378.method_10230" + otherDescriptor), calls);
    }

    @Test
    void sameSignatureDifferentOwnerIsLeftAlone() {
        byte[] rewritten = RegistryCallRedirect.rewrite(classCalling(
                Opcodes.INVOKESTATIC,
                "fixture/Mirror",
                RegistryCallRedirect.VANILLA_REGISTER_NAME,
                RegistryCallRedirect.VANILLA_REGISTER_DESCRIPTOR));

        List<String> calls = callsOf(rewritten);
        assertEquals(List.of("INVOKESTATIC fixture/Mirror.method_10230"
                + RegistryCallRedirect.VANILLA_REGISTER_DESCRIPTOR), calls);
    }

    /** 栈形不变的机器可读依据：三参一返，槽位与返回类型都不变。 */
    @Test
    void wrapperDescriptorKeepsTheSameStackShape() {
        assertEquals(3, argumentsOf(RegistryCallRedirect.VANILLA_REGISTER_DESCRIPTOR),
                "原版入口三个参数");
        assertEquals(3, argumentsOf(RegistryCallRedirect.HOST_DESCRIPTOR), "包装入口也必须三个参数");
        assertEquals("Ljava/lang/Object;",
                org.objectweb.asm.Type.getReturnType(RegistryCallRedirect.HOST_DESCRIPTOR).getDescriptor(),
                "返回类型必须是引用");
        assertEquals("Ljava/lang/Object;",
                org.objectweb.asm.Type.getReturnType(RegistryCallRedirect.VANILLA_REGISTER_DESCRIPTOR).getDescriptor(),
                "原版入口也返回引用，两者栈上等价");
    }

    @Test
    void detectionMatchesRewrite() {
        byte[] matching = classCalling(Opcodes.INVOKESTATIC, RegistryCallRedirect.VANILLA_REGISTER_OWNER,
                RegistryCallRedirect.VANILLA_REGISTER_NAME, RegistryCallRedirect.VANILLA_REGISTER_DESCRIPTOR);
        assertTrue(RegistryCallRedirect.mentionsVanillaRegister(matching));

        byte[] unrelated = classCalling(Opcodes.INVOKEVIRTUAL, RegistryCallRedirect.VANILLA_REGISTER_OWNER,
                RegistryCallRedirect.VANILLA_REGISTER_NAME, RegistryCallRedirect.VANILLA_REGISTER_DESCRIPTOR);
        assertFalse(RegistryCallRedirect.mentionsVanillaRegister(unrelated),
                "非 INVOKESTATIC 不是我们要改的形态");
        assertEquals(callsOf(unrelated), callsOf(RegistryCallRedirect.rewrite(unrelated)),
                "没有匹配项的类必须逐字节不变地透传（这里比对调用表）");
    }

    private static int argumentsOf(String descriptor) {
        return org.objectweb.asm.Type.getArgumentTypes(descriptor).length;
    }

    private static List<String> callsOf(byte[] bytecode) {
        List<String> calls = new ArrayList<>();
        new ClassReader(bytecode).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitMethodInsn(
                            int opcode, String owner, String callName, String callDescriptor, boolean isInterface) {
                        calls.add(opcodeName(opcode) + " " + owner + "." + callName + callDescriptor);
                    }
                };
            }
        }, 0);
        return calls;
    }

    private static String opcodeName(int opcode) {
        return switch (opcode) {
            case Opcodes.INVOKESTATIC -> "INVOKESTATIC";
            case Opcodes.INVOKEVIRTUAL -> "INVOKEVIRTUAL";
            case Opcodes.INVOKESPECIAL -> "INVOKESPECIAL";
            case Opcodes.INVOKEINTERFACE -> "INVOKEINTERFACE";
            default -> "OPCODE_" + opcode;
        };
    }

    /** 造一个只含一条目标调用的类：三个引用进、一个引用出。 */
    private static byte[] classCalling(int opcode, String owner, String name, String descriptor) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, TARGET_OWNER, null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                "register",
                "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;",
                null,
                null);
        method.visitCode();
        method.visitVarInsn(Opcodes.ALOAD, 0);
        method.visitVarInsn(Opcodes.ALOAD, 1);
        method.visitVarInsn(Opcodes.ALOAD, 2);
        method.visitMethodInsn(opcode, owner, name, descriptor, false);
        method.visitInsn(Opcodes.ARETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
