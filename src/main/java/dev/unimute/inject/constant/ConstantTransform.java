package dev.unimute.inject.constant;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.ConstantMatch;
import dev.unimute.inject.InjectionKind;
import dev.unimute.inject.InjectionPlan;
import dev.unimute.inject.injectAt.HandlerLookup;
import dev.unimute.inject.injectAt.HandlerMethod;
import dev.unimute.inject.injectAt.TransformRejection;
import dev.unimute.inject.injectAt.TransformRejectionCode;
import dev.unimute.inject.injectAt.TransformResult;
import dev.unimute.inject.injectAt.TransformSite;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * {@code @ModifyConstant} 的字节码落地：把命中的常量指令换成处理器调用。
 *
 * <p>判据全部取自上游，逐条注明出处：
 *
 * <ol>
 *   <li><b>哪些指令算常量</b>：{@code Bytecode.CONSTANTS_ALL} 覆盖的那些操作码（{@code ICONST_*}、
 *       {@code LCONST_*}、{@code FCONST_*}、{@code DCONST_*}、{@code ACONST_NULL}、{@code BIPUSH}、
 *       {@code SIPUSH}、{@code LDC}，以及 {@code INSTANCEOF}/{@code CHECKCAST} 的类型引用），
 *       值由 {@code Bytecode.getConstant} 给出，类型由 {@code Bytecode.getConstantType} 给出。</li>
 *   <li><b>怎么算命中</b>（{@code BeforeConstant.matchesConstantInsn}）：判别式<b>恰好一个</b>时按值相等；
 *       一个都没有时按<b>处理器返回类型</b>匹配同类型的所有常量。</li>
 *   <li><b>{@code ordinal}</b>（{@code BeforeConstant.find}）：按遍历顺序数命中，{@code -1} 全部、
 *       {@code N} 只取第 N 个；越界是拒绝而不是静默零处。</li>
 *   <li><b>处理器形状</b>（{@code ModifyConstantInjector.invokeConstantHandler} +
 *       {@code Injector.validateParams}）：形参第一位是被改的常量类型，其后可以按顺序接收目标方法的形参前缀；
 *       返回类型必须等于常量类型。{@code INSTANCEOF} 形态（{@code RedirectInjector.injectAtInstanceOf}）
 *       要求形参 {@code (Object, Class)}、返回 {@code boolean}：原地换成
 *       {@code LDC 原类型} + 处理器调用，栈上是「原本的对象 + 原类型」。</li>
 *   <li><b>栈顺序</b>：上游把接收者放进 {@code before}、把捕获形参与调用放进 {@code after}，于是执行序是
 *       {@code this → 常量 → 捕获形参 → 调用}。这里替换常量指令时按同一顺序生成，
 *       {@code INSTANCEOF} 的实例处理器则按上游用 {@code ALOAD 0 + SWAP} 把接收者换到对象下面。</li>
 * </ol>
 *
 * <p>改写是<b>直线替换</b>：不新增跳转目标、不改变任何标签处的栈形，所以原有 {@code StackMapTable}
 * 仍然成立，写出时只重算 maxStack（{@code COMPUTE_MAXS}）。改写后的字节仍由引擎的
 * {@code OutputBytecodeVerifier} 复核。
 */
public final class ConstantTransform {

    private static final Type OBJECT = Type.getObjectType("java/lang/Object");
    private static final Type CLASS = Type.getObjectType("java/lang/Class");
    private static final Type STRING = Type.getObjectType("java/lang/String");

    /** {@code ACONST_NULL} 的标记：{@code Optional} 装不了 null，用哨兵区分「空值」与「不是常量」。 */
    private static final Object NULL_CONSTANT = new Object();

    private ConstantTransform() {}

    /** 一条改写失败：码与理由。 */
    private record Failure(TransformRejectionCode code, String reason) {}

    /**
     * 把一条 {@code @ModifyConstant} 计划写进宿主类字节码。
     *
     * @param hostBytes 宿主类字节码
     * @param plan      注入计划；只有 {@code MODIFY_CONSTANT} 计划由本变换器承担
     * @param handlers  处理器表，用来核对处理器存在、static 性、是否可当接收者
     */
    public static TransformResult apply(byte[] hostBytes, InjectionPlan plan, HandlerLookup handlers) {
        Objects.requireNonNull(hostBytes, "hostBytes");
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(handlers, "handlers");
        ClassNode node = new ClassNode();
        try {
            new ClassReader(hostBytes).accept(node, 0);
        } catch (RuntimeException malformed) {
            return refuseUnreadableHost(malformed);
        }
        String className = node.name.replace('/', '.');
        if (plan.kind() != InjectionKind.MODIFY_CONSTANT) {
            return reject(plan, TransformRejectionCode.KIND_UNSUPPORTED,
                    "@ModifyConstant 变换只承担 MODIFY_CONSTANT 计划，收到 " + plan.kind());
        }
        if (!plan.targetClass().equals(className)) {
            return reject(plan, TransformRejectionCode.TARGET_CLASS_MISMATCH,
                    "计划目标是 " + plan.targetClass() + "，正在变换的类却是 " + className);
        }
        MethodNode method = find(node, plan.targetMethod(), plan.targetDescriptor());
        if (method == null) {
            return reject(plan, TransformRejectionCode.TARGET_METHOD_ABSENT_IN_CLASS,
                    "宿主类 " + className + " 的字节码里没有声明 " + plan.targetSelector());
        }
        ConstantMatch match = plan.constant().orElseThrow(() ->
                new IllegalStateException("@ModifyConstant 计划必须带 @Constant 判别式: " + plan.slotKey()));
        List<TransformRejection> refusals = new ArrayList<>();
        Optional<HandlerMethod> resolved = HandlerLookup.resolve(handlers, plan, className, true, refusals);
        if (resolved.isEmpty()) {
            return new TransformResult.Rejected(refusals);
        }
        HandlerMethod handler = resolved.get();
        boolean targetStatic = (method.access & Opcodes.ACC_STATIC) != 0;
        if (targetStatic && handler.needsReceiver()) {
            return reject(plan, TransformRejectionCode.INSTANCE_HANDLER_IN_STATIC_TARGET,
                    "目标方法 " + plan.targetSelector() + " 是 static，没有 this 可以传给处理器 "
                            + plan.handler());
        }

        List<AbstractInsnNode> matched = new ArrayList<>();
        for (AbstractInsnNode insn : method.instructions) {
            if (matches(insn, match)) {
                matched.add(insn);
            }
        }
        if (matched.isEmpty()) {
            return reject(plan, TransformRejectionCode.AT_TARGET_ABSENT_IN_METHOD,
                    "目标方法 " + plan.targetSelector() + " 里没有与判别式 " + match.describe() + " 匹配的常量指令");
        }
        List<Integer> selected = select(matched.size(), match.ordinal());
        if (selected.isEmpty()) {
            // 上游 InjectionPointData.java:122 把 ordinal 夹成 >= -1，且越界只是「这一轮零命中」，
            // 由 require/expect 决定后果（require 缺省 0 = 放行）。记 AT_TARGET_ABSENT_IN_METHOD
            // 才能走 zeroMatchTolerated 那条宽容路径，记 ORDINAL_OUT_OF_RANGE 会硬拒。
            return reject(plan, TransformRejectionCode.AT_TARGET_ABSENT_IN_METHOD,
                    "判别式 " + match.describe() + " 命中 " + matched.size() + " 处，ordinal="
                            + match.ordinal() + " 这一轮没有目标");
        }
        Type[] targetArgs = Type.getArgumentTypes(method.desc);
        List<TransformSite> sites = new ArrayList<>();
        for (int index : selected) {
            AbstractInsnNode constant = matched.get(index);
            Failure failure = rewrite(method, plan, handler, match, constant, targetArgs, targetStatic);
            if (failure != null) {
                return reject(plan, failure.code(), failure.reason());
            }
            sites.add(new TransformSite(InjectionKind.MODIFY_CONSTANT, AtKind.CONSTANT, plan.targetClass(),
                    plan.targetSelector(), Optional.of(match.describe()), index));
        }
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return new TransformResult.Transformed(writer.toByteArray(), sites);
    }

    /**
     * 按 {@code ordinal} 选命中：{@code -1} 全部，{@code N} 只取第 N 个（0 基，按遍历顺序）。
     *
     * <p>与上游 {@code BeforeConstant.find} 同一个计数方式；负 {@code ordinal} 只有 {@code -1} 合法，
     * 别的负数由解析器拒绝。
     */
    private static List<Integer> select(int matches, int ordinal) {
        if (ordinal == -1) {
            List<Integer> all = new ArrayList<>(matches);
            for (int index = 0; index < matches; index++) {
                all.add(index);
            }
            return all;
        }
        return ordinal < matches ? List.of(ordinal) : List.of();
    }

    /** 判别式命中判定，顺序与 {@code BeforeConstant.matchesConstantInsn} 一致。 */
    private static boolean matches(AbstractInsnNode insn, ConstantMatch match) {
        return constantValue(insn).filter(constant -> hits(constant, match)).isPresent();
    }

    /** 一条常量指令的值是否命中判别式；非常量指令上面的 {@link #matches} 已经排除。 */
    private static boolean hits(Object constant, ConstantMatch match) {
        if (match.kind() == ConstantMatch.Kind.BY_TYPE) {
            return constantType(constant).getDescriptor().equals(match.type());
        }
        Object expected = match.value().orElse(null);
        return switch (match.kind()) {
            case INT -> constant instanceof Integer && constant.equals(expected);
            case LONG -> constant instanceof Long && constant.equals(expected);
            case FLOAT -> constant instanceof Float number && number.doubleValue() == (Double) expected;
            case DOUBLE -> constant instanceof Double number && number.doubleValue() == (Double) expected;
            case STRING -> constant instanceof String && constant.equals(expected);
            case CLASS -> constant instanceof Type type && ("L" + expected + ";").equals(type.getDescriptor());
            case NULL -> constant == NULL_CONSTANT && Boolean.TRUE.equals(expected);
            case BY_TYPE -> false;
        };
    }

    /** 指令的常量值；不是常量指令时为空。 */
    private static Optional<Object> constantValue(AbstractInsnNode insn) {
        int opcode = insn.getOpcode();
        if (opcode == Opcodes.ACONST_NULL) {
            return Optional.of(NULL_CONSTANT);
        }
        if (insn instanceof IntInsnNode push && (opcode == Opcodes.BIPUSH || opcode == Opcodes.SIPUSH)) {
            return Optional.of(push.operand);
        }
        if (insn instanceof LdcInsnNode ldc) {
            Object payload = ldc.cst;
            if (payload instanceof Integer || payload instanceof Float || payload instanceof Long
                    || payload instanceof Double || payload instanceof String || payload instanceof Type) {
                return Optional.of(payload);
            }
            return Optional.empty();
        }
        if (insn instanceof TypeInsnNode type) {
            return Optional.of(Type.getObjectType(type.desc));
        }
        if (!(insn instanceof InsnNode)) {
            return Optional.empty();
        }
        if (opcode >= Opcodes.ICONST_M1 && opcode <= Opcodes.ICONST_5) {
            return Optional.of(opcode - Opcodes.ICONST_0);
        }
        if (opcode == Opcodes.LCONST_0 || opcode == Opcodes.LCONST_1) {
            return Optional.of((long) (opcode - Opcodes.LCONST_0));
        }
        if (opcode >= Opcodes.FCONST_0 && opcode <= Opcodes.FCONST_2) {
            return Optional.of((float) (opcode - Opcodes.FCONST_0));
        }
        if (opcode == Opcodes.DCONST_0 || opcode == Opcodes.DCONST_1) {
            return Optional.of((double) (opcode - Opcodes.DCONST_0));
        }
        return Optional.empty();
    }

    /** 常量在 JVM 里的类型，与 {@code Bytecode.getConstantType} 一致。 */
    private static Type constantType(Object constant) {
        if (constant == NULL_CONSTANT) {
            return OBJECT;
        }
        if (constant instanceof Integer) {
            return Type.INT_TYPE;
        }
        if (constant instanceof Float) {
            return Type.FLOAT_TYPE;
        }
        if (constant instanceof Long) {
            return Type.LONG_TYPE;
        }
        if (constant instanceof Double) {
            return Type.DOUBLE_TYPE;
        }
        if (constant instanceof String) {
            return STRING;
        }
        return CLASS;
    }

    /** 把一条命中改写成处理器调用；返回空表示已写入。 */
    private static Failure rewrite(
            MethodNode method,
            InjectionPlan plan,
            HandlerMethod handler,
            ConstantMatch match,
            AbstractInsnNode constant,
            Type[] targetArgs,
            boolean targetStatic) {
        if (constant instanceof TypeInsnNode type) {
            if (constant.getOpcode() != Opcodes.INSTANCEOF) {
                return new Failure(TransformRejectionCode.CONSTANT_POINT_UNSUPPORTED,
                        "判别式 " + match.describe()
                                + " 命中的是 CHECKCAST；上游 @ModifyConstant 只改 INSTANCEOF 与常量加载");
            }
            return rewriteInstanceOf(method, handler, constant, type, targetArgs, targetStatic);
        }
        Type constantType = constantType(constantValue(constant).orElseThrow());
        Type[] params = Type.getArgumentTypes(handler.descriptor());
        if (params.length < 1 || !params[0].equals(constantType)) {
            return new Failure(TransformRejectionCode.CONSTANT_HANDLER_SHAPE_UNSUPPORTED,
                    "处理器 " + plan.handler() + " 的形参第一位应为 " + constantType.getDescriptor()
                            + "（被判别的常量类型），实际是 "
                            + (params.length == 0 ? "无参数" : params[0].getDescriptor()));
        }
        Type returned = Type.getReturnType(handler.descriptor());
        if (!handler.returnCoercible(constantType)) {
            // 与 @Redirect 同一分法：标了 @Coerce 而宽度判不了，归我方债（缺类层级表）；没标是签名错误，归模组。
            return new Failure(
                    handler.returnCoerced()
                            ? TransformRejectionCode.HANDLER_COERCION_UNSUPPORTED
                            : TransformRejectionCode.CONSTANT_HANDLER_SHAPE_UNSUPPORTED,
                    "处理器 " + plan.handler() + " 的返回类型应为 " + constantType.getDescriptor()
                            + "，实际是 " + returned.getDescriptor()
                            + (handler.returnCoerced()
                                    ? "：方法上标了 @Coerce，但这个宽度要类层级表才判得了，我们没有那张表"
                                    : "：上游这里要求方法上标 @Coerce，否则算签名错误"));
        }
        String captureFailure = captureFailure(params, 1, targetArgs);
        if (captureFailure != null) {
            return new Failure(TransformRejectionCode.CONSTANT_HANDLER_CAPTURE_MISMATCH, captureFailure);
        }
        InsnList replacement = new InsnList();
        if (handler.needsReceiver()) {
            replacement.add(new VarInsnNode(Opcodes.ALOAD, 0));
        }
        replacement.add(copy(constant));
        appendCaptured(replacement, params, 1, targetArgs, targetStatic);
        replacement.add(invocation(handler));
        handler.returnCast(constantType).ifPresent(descriptor ->
                replacement.add(new TypeInsnNode(Opcodes.CHECKCAST, Type.getType(descriptor).getInternalName())));
        method.instructions.insert(constant, replacement);
        method.instructions.remove(constant);
        return null;
    }

    /**
     * {@code INSTANCEOF} 的改写（{@code RedirectInjector.injectAtInstanceOf}）：
     * 原地换成 {@code LDC 原类型} + 处理器调用，栈上是「原本的对象 + 原类型」。
     */
    private static Failure rewriteInstanceOf(
            MethodNode method,
            HandlerMethod handler,
            AbstractInsnNode constant,
            TypeInsnNode type,
            Type[] targetArgs,
            boolean targetStatic) {
        Type[] params = Type.getArgumentTypes(handler.descriptor());
        Type returned = Type.getReturnType(handler.descriptor());
        if (returned.equals(CLASS)) {
            return new Failure(TransformRejectionCode.CONSTANT_INSTANCEOF_HANDLER_UNSUPPORTED,
                    "INSTANCEOF 的动态形态（处理器返回 Class 后再做 isAssignableFrom）本层未实现；"
                            + "请把处理器改成返回 boolean");
        }
        if (!returned.equals(Type.BOOLEAN_TYPE)) {
            return new Failure(TransformRejectionCode.CONSTANT_INSTANCEOF_HANDLER_UNSUPPORTED,
                    "INSTANCEOF 的处理器返回类型应为 Z，实际是 " + returned.getDescriptor());
        }
        if (params.length < 2 || !params[0].equals(OBJECT) || !params[1].equals(CLASS)) {
            return new Failure(TransformRejectionCode.CONSTANT_HANDLER_SHAPE_UNSUPPORTED,
                    "INSTANCEOF 的处理器形参应以 (Ljava/lang/Object;Ljava/lang/Class;) 开头");
        }
        String captureFailure = captureFailure(params, 2, targetArgs);
        if (captureFailure != null) {
            return new Failure(TransformRejectionCode.CONSTANT_HANDLER_CAPTURE_MISMATCH, captureFailure);
        }
        InsnList replacement = new InsnList();
        if (handler.needsReceiver()) {
            replacement.add(new VarInsnNode(Opcodes.ALOAD, 0));
            replacement.add(new InsnNode(Opcodes.SWAP));
        }
        replacement.add(new LdcInsnNode(Type.getObjectType(type.desc)));
        appendCaptured(replacement, params, 2, targetArgs, targetStatic);
        replacement.add(invocation(handler));
        method.instructions.insert(constant, replacement);
        method.instructions.remove(constant);
        return null;
    }

    /** 捕获形参与目标方法形参前缀逐位比对；返回空表示通过。 */
    private static String captureFailure(Type[] params, int base, Type[] targetArgs) {
        int captured = params.length - base;
        if (captured > targetArgs.length) {
            return "处理器多出 " + captured + " 个捕获形参，超过目标方法形参个数 " + targetArgs.length
                    + "：上游约定多出的形参按顺序接收目标方法形参，数量超出即不成立";
        }
        for (int index = 0; index < captured; index++) {
            Type expected = targetArgs[index];
            Type actual = params[base + index];
            if (!actual.equals(expected)) {
                return "处理器第 " + (base + index + 1) + " 个形参是 " + actual.getDescriptor()
                        + "，而目标方法第 " + (index + 1) + " 个形参是 " + expected.getDescriptor()
                        + "：捕获按位置逐位相等，不做类型转换（@Coerce 未实现）";
            }
        }
        return null;
    }

    /** 按捕获个数把目标方法形参压回栈。 */
    private static void appendCaptured(
            InsnList list, Type[] params, int base, Type[] targetArgs, boolean targetStatic) {
        int captured = params.length - base;
        int slot = targetStatic ? 0 : 1;
        for (int index = 0; index < captured; index++) {
            list.add(new VarInsnNode(targetArgs[index].getOpcode(Opcodes.ILOAD), slot));
            slot += targetArgs[index].getSize();
        }
    }

    private static MethodInsnNode invocation(HandlerMethod handler) {
        if (handler.isStatic()) {
            return new MethodInsnNode(Opcodes.INVOKESTATIC, handler.owner(), handler.name(),
                    handler.descriptor(), handler.ownerIsInterface());
        }
        return new MethodInsnNode(Opcodes.INVOKESPECIAL, handler.owner(), handler.name(),
                handler.descriptor(), false);
    }

    /** 复制一条常量加载指令。 */
    private static AbstractInsnNode copy(AbstractInsnNode constant) {
        if (constant instanceof IntInsnNode push) {
            return new IntInsnNode(push.getOpcode(), push.operand);
        }
        if (constant instanceof LdcInsnNode ldc) {
            return new LdcInsnNode(ldc.cst);
        }
        return new InsnNode(constant.getOpcode());
    }

    private static MethodNode find(ClassNode node, String name, String descriptor) {
        for (MethodNode method : node.methods) {
            if (method.name.equals(name) && method.desc.equals(descriptor)) {
                return method;
            }
        }
        return null;
    }

    private static TransformResult refuseUnreadableHost(RuntimeException malformed) {
        return new TransformResult.Rejected(List.of(new TransformRejection(
                TransformRejectionCode.HOST_UNREADABLE,
                "<unreadable>",
                "<class>",
                "<none>",
                "class 字节码无法解析: " + malformed.getMessage())));
    }

    private static TransformResult reject(InjectionPlan plan, TransformRejectionCode code, String reason) {
        return new TransformResult.Rejected(List.of(new TransformRejection(
                code, plan.targetClass(), plan.targetSelector(), plan.handler(), reason)));
    }
}
