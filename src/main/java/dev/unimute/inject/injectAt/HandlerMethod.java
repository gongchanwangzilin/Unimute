package dev.unimute.inject.injectAt;

import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 一个处理器方法在 Mixin 类字节码里的事实：所属类、名称、描述符、访问标志。
 *
 * <p>字段取自字节码而不是调用方声称的计划文本：计划里的 {@code handler} 只是 {@code name+descriptor}，
 * 它是否真的存在、是不是 {@code static}、对宿主类可不可见，都只能从 Mixin 类自身读出来。
 *
 * @param owner             处理器所属类（内部名，取自 Mixin 类自己的字节码）
 * @param name              方法名
 * @param descriptor        方法描述符
 * @param access            方法访问标志
 * @param ownerIsInterface  所属类是不是接口（决定 {@code INVOKESTATIC} 的 {@code itf} 标志）
 */
public record HandlerMethod(String owner, String name, String descriptor, int access, boolean ownerIsInterface) {

    public HandlerMethod {
        if (owner == null || owner.isBlank()) {
            throw new IllegalArgumentException("handlerMethod.owner 不得为空");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("handlerMethod.name 不得为空");
        }
        if (descriptor == null || descriptor.isBlank()) {
            throw new IllegalArgumentException("handlerMethod.descriptor 不得为空");
        }
    }

    public boolean isStatic() {
        return (access & Opcodes.ACC_STATIC) != 0;
    }

    /**
     * 处理器能不能被宿主类直接调用。private 一律不行；包可见 / protected 只在同一个包里才行。
     *
     * <p>这道核对的作用是让 {@code IllegalAccessError} 在变换期就变成带码的拒绝，而不是等运行期才炸。
     */
    public boolean isAccessibleFrom(String hostClass) {
        if ((access & Opcodes.ACC_PUBLIC) != 0) {
            return true;
        }
        if ((access & Opcodes.ACC_PRIVATE) != 0) {
            return false;
        }
        return packageOf(owner).equals(packageOf(hostClass));
    }

    /**
     * 把调用该处理器的 {@code INVOKESTATIC} 写进目标方法。
     *
     * <p>v1 只认静态处理器；非 static 处理器拒绝在此处抛异常，而不是悄悄生成一条会抛
     * {@code IncompatibleClassChangeError} 的指令——变换器在调用本方法前已经核对过。
     */
    public void emitInvocation(MethodVisitor visitor) {
        if (!isStatic()) {
            throw new IllegalStateException(
                    "处理器 " + owner + "#" + name + descriptor + " 不是 static，不能生成 INVOKESTATIC");
        }
        visitor.visitMethodInsn(Opcodes.INVOKESTATIC, owner, name, descriptor, ownerIsInterface);
    }

    private static String packageOf(String className) {
        String normalized = className.replace('.', '/');
        int slash = normalized.lastIndexOf('/');
        return slash < 0 ? "" : normalized.substring(0, slash);
    }
}
