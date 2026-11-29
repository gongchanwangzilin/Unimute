package dev.unimute.host;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 写回前的不变式：**输入有泛型签名、输出没有**就是我们把字节写坏了，当场拒绝并点名类与成员。
 *
 * <p>为什么这条必须存在：改写路径曾经把类、字段、方法三处 {@code signature} 一律写成 {@code null}，
 * 于是整份游戏的泛型元数据消失，而症状要到运行期由第一个用反射读泛型的库（Gson 的匿名 {@code TypeToken}）
 * 撞出来——那时我们已经不知道是谁丢的。丢签名是**我们写坏了**，归 {@code WRITTEN_BYTECODE_INVALID}，
 * 不是模组缺陷。
 *
 * <p>它判的是「同一份类字节在改写前后」：只看输出无法区分「本来没有签名」与「被我们抹掉」，
 * 而这正是这条不变式要分的那件事。
 */
final class SignaturePreservation {

    private SignaturePreservation() {}

    /**
     * 断言改写没有丢签名。
     *
     * @param className 改写后（intermediary）内部名，只用于证据
     * @param original  改写前的字节
     * @param rewritten 改写后的字节
     * @throws IllegalStateException 有成员在改写前带签名、改写后签名消失
     */
    static void requirePreserved(String className, byte[] original, byte[] rewritten) {
        java.util.List<String> before = signaturesOf(original);
        java.util.List<String> after = signaturesOf(rewritten);
        if (before.size() != after.size()) {
            throw new IllegalStateException(HostFailure.WRITTEN_BYTECODE_INVALID + ": " + className
                    + " 改写后成员数变了（前 " + before.size() + " 后 " + after.size() + "）——字节是我们写坏的");
        }
        for (int index = 0; index < before.size(); index++) {
            String originalSignature = before.get(index);
            String writtenSignature = after.get(index);
            if (!originalSignature.isBlank() && writtenSignature.isBlank()) {
                throw new IllegalStateException(HostFailure.WRITTEN_BYTECODE_INVALID + ": " + className
                        + " 改写后丢了第 " + (index + 1) + " 处泛型签名（原签名 " + originalSignature
                        + "）——这是我们写坏了字节，不是模组的问题");
            }
        }
    }

    /**
     * 按**声明次序**取出类与每个成员的签名（没有签名时是空串）。
     *
     * <p>为什么不按「名字 + 描述符」做键：改写会把名字与描述符一起换掉，键对不上就会把
     * 「签名被换名」误报成「签名丢了」。次序由 ASM 保证与输入一致，判的是同一件事：
     * 这一处进来时有签名，出去时必须还有。
     */
    private static java.util.List<String> signaturesOf(byte[] bytes) {
        java.util.List<String> signatures = new java.util.ArrayList<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visit(
                    int version, int access, String name, String signature, String superName, String[] interfaces) {
                signatures.add(signature == null ? "" : signature);
            }

            @Override
            public FieldVisitor visitField(
                    int access, String name, String descriptor, String signature, Object value) {
                signatures.add(signature == null ? "" : signature);
                return null;
            }

            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                signatures.add(signature == null ? "" : signature);
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return signatures;
    }
}
