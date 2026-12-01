package dev.unimute.inject.injectAt;

import java.util.Optional;
import java.util.Set;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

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
 * @param coerced           标了 {@code @Coerce} 的形参下标（0 起）：这些位置允许声明一个与目标形参不同的类型，
 *                          发调用前按声明类型做一次 {@code CHECKCAST}。上游 {@code CallbackInjector#checkDescriptor}
 *                          就是这么判的：位置相同即过，不同则必须带 {@code @Coerce}，且 {@code canCoerce} 肯才行
 * @param returnCoerced     方法本身标了 {@code @Coerce}：返回值允许声明成目标类型的<b>父类型</b>
 *                          （例如目标要 {@code Flag}、处理器返回 {@code Object}），发调用后按目标类型补一次
 *                          {@code CHECKCAST}。上游 {@code Injector#validateParams} 用
 *                          {@code checkCoerce(-1, …)} 读这一位，{@code RedirectInjector} 据它决定是否
 *                          在 {@code :407} 处插 {@code CHECKCAST}
 */
public record HandlerMethod(String owner, String name, String descriptor, int access, boolean ownerIsInterface,
        Set<Integer> coerced, boolean returnCoerced) {

    /** 没有 {@code @Coerce} 形参的处理器：绝大多数处理器都是这一形态。 */
    public HandlerMethod(
            String owner, String name, String descriptor, int access, boolean ownerIsInterface) {
        this(owner, name, descriptor, access, ownerIsInterface, Set.of(), false);
    }

    /** 只有形参标了 {@code @Coerce}、方法本身没标的处理器。 */
    public HandlerMethod(String owner, String name, String descriptor, int access, boolean ownerIsInterface,
            Set<Integer> coerced) {
        this(owner, name, descriptor, access, ownerIsInterface, coerced, false);
    }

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
        coerced = coerced == null ? Set.of() : Set.copyOf(coerced);
    }

    /** 第 {@code index} 个形参有没有 {@code @Coerce}。 */
    public boolean isCoerced(int index) {
        return coerced.contains(index);
    }

    /** 处理器的返回类型。 */
    public Type returnType() {
        return Type.getReturnType(descriptor);
    }

    /** 返回值位是不是与调用点要求一致：上游 {@code Injector#checkCoerce} 的「相等即过」。 */
    public boolean returnMatches(Type expected) {
        return returnType().equals(expected);
    }

    /**
     * 返回值位能不能放行：上游 {@code Injector#canCoerce} 的本地版本。
     *
     * <p>引用类型只认「声明的是目标的父类型」，基本类型只认向 {@code int} 的数值拓宽
     * （{@code byte/short/char/boolean -> int}，上游 {@code canCoerce(char,char)} 就这一条）。
     * 我们手上没有运行期类层级表，所以父类型这一档只接受 {@code java/lang/Object}——它对任何引用类型都成立，
     * 不需要查表。其余父类型关系一律判不可强转：宁可少一条能力，也不发一条可能抛
     * {@code ClassCastException} 的 {@code CHECKCAST}。
     */
    public boolean returnCoercible(Type expected) {
        if (returnMatches(expected)) {
            return true;
        }
        if (!returnCoerced) {
            return false;
        }
        Type declared = returnType();
        boolean narrowsToInt = expected.getSort() == Type.INT && declared.getSort() != Type.VOID
                && "IBSCZ".indexOf(declared.getDescriptor().charAt(0)) >= 0;
        if (narrowsToInt) {
            return true;
        }
        return expected.getSort() >= Type.ARRAY && declared.getSort() == Type.OBJECT
                && "Ljava/lang/Object;".equals(declared.getDescriptor());
    }

    /**
     * 放行之后要在调用处补的那条 {@code CHECKCAST} 的目标类型；空表示不用补。
     *
     * <p>只有引用类型需要这一步：基本类型之间的拓宽在栈上没有区别（{@code boolean} 与 {@code int} 同是 {@code I}）。
     * 上游 {@code RedirectInjector:407} 判的也是 {@code returnType.getSort() >= Type.ARRAY}。
     */
    public Optional<String> returnCast(Type expected) {
        if (returnMatches(expected) || expected.getSort() < Type.ARRAY) {
            return Optional.empty();
        }
        return Optional.of(expected.getDescriptor());
    }

    /** 处理器的形参类型表。 */
    public Type[] argumentTypes() {
        return Type.getArgumentTypes(descriptor);
    }

    public boolean isStatic() {
        return (access & Opcodes.ACC_STATIC) != 0;
    }

    /**
     * 处理器能不能被宿主类直接调用。private 一律不行；包可见 / protected 只在同一个包里才行。
     *
     * <p>已经合入宿主的实例处理器（{@code owner} 就是宿主）不受这条限制：它在合入后就是宿主的私有成员，
     * 同类的 {@code INVOKESPECIAL} 天然可见。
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
     * 把处理器调用写进目标方法。
     *
     * <p>静态处理器走 {@code INVOKESTATIC}；实例处理器走 {@code ALOAD 0} + {@code INVOKESPECIAL}——
     * 前提是它已经被合入宿主（{@code owner} 就是宿主本身），调用方在调用本方法前必须核对这一点。
     * 两种形态都不改变参数栈形状，只有实例形态多压一次 {@code this}，所以调用方要相应抬高 {@code max_stack}。
     */
    public void emitInvocation(MethodVisitor visitor) {
        if (!isStatic()) {
            visitor.visitVarInsn(Opcodes.ALOAD, 0);
            visitor.visitMethodInsn(Opcodes.INVOKESPECIAL, owner, name, descriptor, false);
            return;
        }
        visitor.visitMethodInsn(Opcodes.INVOKESTATIC, owner, name, descriptor, ownerIsInterface);
    }

    /** 调用这个处理器要不要先在栈上放一个 {@code this}。 */
    public boolean needsReceiver() {
        return !isStatic();
    }

    private static String packageOf(String className) {
        String normalized = className.replace('.', '/');
        int slash = normalized.lastIndexOf('/');
        return slash < 0 ? "" : normalized.substring(0, slash);
    }
}
