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

    /**
     * 返回值这一位：上游 {@code Injector#validateParams} 里那一行 {@code checkCoerce(-1, ...)}。
     *
     * <p>四种结局，每种只对应一个动作：
     * <ul>
     *   <li>类型相同 → 原样透传；</li>
     *   <li>基本类型 {@code IBSCZ -> I} → 放行，栈上没有区别（上游 {@code canCoerce(char,char)} 就这一条）；</li>
     *   <li>引用类型且层级查询说 {@code YES} → 放行并补 {@code CHECKCAST} 到目标类型
     *       （上游 {@code RedirectInjector:407} 只在 {@code sort >= ARRAY} 时发这一步）；</li>
     *   <li>层级查询说 {@code NO} → 拒绝，归模组（上游同一位置也会拒）；
     *       说 {@code UNKNOWN} → 拒绝，归我方债（{@code HANDLER_COERCION_UNSUPPORTED}）。</li>
     * </ul>
     *
     * <p>{@code java/lang/Object} 这一档不查表就放行：凡引用类型都可赋给 {@code Object}，是 JVM 层面的事实。
     *
     * @param expected     调用点要求的返回类型
     * @param types        类型层级查询端口；没有数据时传 {@link dev.unimute.inject.TypeAssignability#NONE}
     * @param modDefectCode 确知不可赋值时用的码（各变换器自己的模组缺陷码）
     */
    public ReturnCoercion returnCoercion(
            Type expected, dev.unimute.inject.TypeAssignability types, TransformRejectionCode modDefectCode) {
        Type declared = returnType();
        if (declared.equals(expected)) {
            return ReturnCoercion.accepted(null);
        }
        if (!returnCoerced) {
            return ReturnCoercion.refused(modDefectCode,
                    "处理器 " + name + " 声明返回 " + declared.getDescriptor()
                            + "，被替换的位置要 " + expected.getDescriptor()
                            + "：上游这里要求方法上标 @Coerce，否则算签名错误");
        }
        boolean narrowsToInt = expected.getSort() == Type.INT && declared.getSort() != Type.VOID
                && "IBSCZ".indexOf(declared.getDescriptor().charAt(0)) >= 0;
        if (narrowsToInt) {
            return ReturnCoercion.accepted(null);
        }
        if (declared.getSort() != Type.OBJECT || expected.getSort() < Type.ARRAY) {
            return ReturnCoercion.refused(TransformRejectionCode.HANDLER_COERCION_UNSUPPORTED,
                    "处理器 " + name + " 标了 @Coerce，但 " + declared.getDescriptor() + " 与 "
                            + expected.getDescriptor() + " 不是「父类型 ← 子类型」这一档，强转在这里没有意义");
        }
        boolean rootDeclared = "Ljava/lang/Object;".equals(declared.getDescriptor());
        dev.unimute.inject.TypeAssignability.Answer answer = rootDeclared
                ? dev.unimute.inject.TypeAssignability.Answer.YES
                : types.assignable(expected.getInternalName(), declared.getInternalName());
        return switch (answer) {
            case YES -> ReturnCoercion.accepted(expected.getDescriptor());
            case NO -> ReturnCoercion.refused(modDefectCode,
                    "处理器 " + name + " 标了 @Coerce 声明返回 " + declared.getDescriptor() + "，而 "
                            + expected.getDescriptor() + " 不能赋给它：上游在同一个位置也会判签名错误");
            case UNKNOWN -> ReturnCoercion.refused(TransformRejectionCode.HANDLER_COERCION_UNSUPPORTED,
                    "处理器 " + name + " 标了 @Coerce 声明返回 " + declared.getDescriptor() + "，而 "
                            + expected.getDescriptor() + " 能不能赋给它我们查不到（索引里没有这两端的层级）："
                            + "这是我们的债，不是模组写错");
        };
    }

    /**
     * 返回值这一位的判决：放行时给要补的 {@code CHECKCAST} 目标描述符（{@code null} 表示不用补），
     * 拒绝时给码与理由。
     */
    public record ReturnCoercion(Optional<String> castDescriptor, TransformRejectionCode code, String refusal) {

        static ReturnCoercion accepted(String castDescriptor) {
            return new ReturnCoercion(Optional.ofNullable(castDescriptor), null, null);
        }

        static ReturnCoercion refused(TransformRejectionCode code, String reason) {
            return new ReturnCoercion(Optional.empty(), code, reason);
        }

        /** 放行了吗。 */
        public boolean accepted() {
            return refusal == null;
        }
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
