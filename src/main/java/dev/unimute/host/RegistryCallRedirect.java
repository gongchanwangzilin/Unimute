package dev.unimute.host;

import java.util.Objects;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 把模组字节码里对原版注册入口的调用改成包装式入口：**先记账、再原样调原版方法**。
 *
 * <h2>为什么只能「包一层」</h2>
 *
 * <p>包装在任何情况下都不改变游戏行为——我们最多记错账，不会让模组注册失败；反过来，自己实现注册语义一旦
 * 有偏差，崩点会落在游戏里、落在模组看不到的地方（`COMPUTE_MAXS` 与 `@Redirect` 落点那两次都是这个形态）。
 *
 * <h2>改写的边界（写死，不许放宽）</h2>
 *
 * <ol>
 *   <li><b>三者全匹配才改</b>：owner = {@code net/minecraft/class_2378}、name = {@code method_10230}、
 *       描述符是 {@code (L…class_2378;L…class_2960;Ljava/lang/Object;)Ljava/lang/Object;}。不按名字前缀、
 *       不按模糊匹配——同描述符同名的私有助手是这个仓库反复踩过的形态；</li>
 *   <li><b>只改模组自己的类</b>：宿主类与库类不走这条改写（调用点在 {@link ModClassLoader} 的 {@code findClass}）；</li>
 *   <li><b>栈形不变</b>：三个引用进、一个引用出，与包装入口 {@code (Object,Object,Object)Object} 完全一致，
 *       因此不需要重算 {@code StackMapTable}；</li>
 *   <li><b>不认识的形态一律不动、也不记缺口</b>：改写器不是判据，改不动只影响账，不影响行为。</li>
 * </ol>
 */
final class RegistryCallRedirect {

    /** 原版注册表（{@code net.minecraft.core.Registry}）。 */
    static final String VANILLA_REGISTER_OWNER = "net/minecraft/class_2378";

    /** 原版注册入口的方法名。 */
    static final String VANILLA_REGISTER_NAME = "method_10230";

    /** 原版注册入口的描述符：{@code (Registry, ResourceLocation, Object) Object}。 */
    static final String VANILLA_REGISTER_DESCRIPTOR =
            "(Lnet/minecraft/class_2378;Lnet/minecraft/class_2960;Ljava/lang/Object;)Ljava/lang/Object;";

    /** 包装入口所在类。 */
    static final String HOST_OWNER = "dev/unimute/host/HostBridge";

    /** 包装入口。 */
    static final String HOST_NAME = "method_10230";

    /** 包装入口的描述符：参数放宽成 {@code Object}，槽位与返回值不变。 */
    static final String HOST_DESCRIPTOR =
            "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;";

    private RegistryCallRedirect() {}

    /** 只改三者全匹配的那一条调用，其余原样透传；输入不合法由 {@link ClassReader} 抛。 */
    static byte[] rewrite(byte[] classBytes) {
        Objects.requireNonNull(classBytes, "classBytes");
        ClassReader reader = new ClassReader(classBytes);
        ClassWriter writer = new ClassWriter(reader, 0);
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                MethodVisitor delegate = super.visitMethod(access, name, descriptor, signature, exceptions);
                return new MethodVisitor(Opcodes.ASM9, delegate) {
                    @Override
                    public void visitMethodInsn(
                            int opcode, String owner, String callName, String callDescriptor, boolean isInterface) {
                        if (opcode == Opcodes.INVOKESTATIC
                                && VANILLA_REGISTER_OWNER.equals(owner)
                                && VANILLA_REGISTER_NAME.equals(callName)
                                && VANILLA_REGISTER_DESCRIPTOR.equals(callDescriptor)) {
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, HOST_OWNER, HOST_NAME, HOST_DESCRIPTOR, false);
                            return;
                        }
                        super.visitMethodInsn(opcode, owner, callName, callDescriptor, isInterface);
                    }
                };
            }
        }, 0);
        return writer.toByteArray();
    }

    /** 这一段字节里有没有我们要改的那一条（没有就原样返回，省掉一次写回）。 */
    static boolean mentionsVanillaRegister(byte[] classBytes) {
        Objects.requireNonNull(classBytes, "classBytes");
        ClassReader reader = new ClassReader(classBytes);
        boolean[] found = {false};
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitMethodInsn(
                            int opcode, String owner, String callName, String callDescriptor, boolean isInterface) {
                        if (opcode == Opcodes.INVOKESTATIC
                                && VANILLA_REGISTER_OWNER.equals(owner)
                                && VANILLA_REGISTER_NAME.equals(callName)
                                && VANILLA_REGISTER_DESCRIPTOR.equals(callDescriptor)) {
                            found[0] = true;
                        }
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return found[0];
    }
}
