package dev.unimute.inject.arg;

import dev.unimute.inject.injectAt.FrameHierarchy;
import dev.unimute.inject.injectAt.HandlerMethod;
import dev.unimute.inject.injectAt.StackSpill;
import dev.unimute.inject.injectAt.TransformRejection;
import dev.unimute.inject.injectAt.TransformRejectionCode;
import dev.unimute.inject.injectAt.TransformResult;
import dev.unimute.inject.injectAt.TransformSite;
import dev.unimute.inject.InjectionKind;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * {@code @ModifyArg} / {@code @ModifyVariable} 的字节码落地：把已定位的那个值过一遍处理器，再按原处接着走。
 *
 * <p>两族的改写位置只差一步，所以共用一套：
 *
 * <ul>
 *   <li>{@code @ModifyArg}：被改的实参此刻在<b>操作数栈上</b>，而且下面还压着别的实参。就地换那一格不可能，
 *       所以先把这次调用的全部操作数搬进临时槽（{@link StackSpill}），再按原顺序逐格压回——轮到第 k 格时
 *       先过一次处理器——最后才发出原调用。压回的顺序与搬运前逐位相同，调用点的栈形状不变。</li>
 *   <li>{@code @ModifyVariable}：{@code STORE} 时值在栈顶、还没进槽，处理器插在 store <b>之前</b>；
 *       {@code LOAD} 时值刚出槽，处理器插在 load <b>之后</b>。两种都不用搬运。</li>
 * </ul>
 *
 * <p>处理器的形状是硬判据：必须 {@code static}，且类型与被改写的那一格逐位相等（{@code (T)T}）。
 * 形状不符一律带码拒——{@code long}/{@code double} 若被当 {@code int} 处理，写出去的是坏字节码。
 */
public final class ArgTransform {

    private ArgTransform() {}

    /**
     * 把一条实参族计划写进宿主字节码。
     *
     * @param hostBytes 宿主字节码
     * @param plan      计划（{@code MODIFY_ARG} / {@code MODIFY_ARGS} / {@code MODIFY_VARIABLE}）
     * @param points    已定位的注入点，来自 {@link ArgPointResolver}
     * @param handler   处理器；必须是 static，形状由本变换核对
     */
    public static TransformResult apply(
            byte[] hostBytes, ArgPlan plan, List<ArgPoint> points, HandlerMethod handler) {
        return apply(hostBytes, plan, points, handler, Map.of());
    }

    /**
     * 带宿主类表的写法：插入一条调用会让原栈帧表失效，重算帧需要类型层级。
     *
     * <p>此前这里用 {@code COMPUTE_MAXS}：它只算 maxStack/maxLocals，**不重算 StackMapTable**，
     * 于是插进去的指令让原帧与实际栈形对不上，校验器直接判坏字节码——上报的
     * {@code INJECT_OUTPUT_BYTECODE_INVALID} 就是这个，而真因是我们自己的 writer 选错了模式。
     * 现在与 {@code InjectTransform} 同源：{@link FrameHierarchy} 出 writer，读的时候展开帧。
     */
    public static TransformResult apply(
            byte[] hostBytes, ArgPlan plan, List<ArgPoint> points, HandlerMethod handler,
            Map<String, byte[]> classTable) {
        Objects.requireNonNull(hostBytes, "hostBytes");
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(points, "points");
        Objects.requireNonNull(handler, "handler");
        if (points.isEmpty()) {
            return rejected(plan, TransformRejectionCode.ARG_POINT_UNMATCHED,
                    "@" + plan.annotation() + " 在 " + plan.targetSelector() + " 里没有定位到注入点");
        }
        if (!handler.isStatic() && !handler.owner().equals(plan.targetClass().replace('.', '/'))) {
            return rejected(plan, TransformRejectionCode.ARG_INSTANCE_HANDLER_UNIMPLEMENTED,
                    "处理器 " + handler.name() + handler.descriptor() + " 是实例方法：上游靠 MixinMerge 把混合类实例"
                            + "（this）压进调用，我们没有这一层，因此这条声明不落地。"
                            + "这是我们没实现的能力，不是模组写错了注解——它按上游写法写是对的");
        }
        MethodFacts facts;
        try {
            facts = MethodFacts.of(hostBytes, plan);
        } catch (IllegalArgumentException malformed) {
            return new TransformResult.Rejected(List.of(refuse(
                    plan, TransformRejectionCode.HOST_UNREADABLE,
                    "class 字节码无法解析: " + malformed.getMessage())));
        }
        if (!handler.isStatic() && facts.method().map(MethodShape::isStatic).orElse(false)) {
            return rejected(plan, TransformRejectionCode.ARG_HANDLER_NOT_STATIC,
                    "处理器 " + handler.name() + handler.descriptor() + " 是实例方法，而目标方法 "
                            + plan.targetSelector() + " 是 static：槽 0 里不是接收者");
        }
        if (facts.method().isEmpty()) {
            return rejected(plan, TransformRejectionCode.TARGET_METHOD_ABSENT_IN_CLASS,
                    "宿主类 " + plan.targetClass() + " 的字节码里没有声明 " + plan.targetSelector());
        }
        Map<Integer, Rewrite> rewrites = new TreeMap<>();
        List<TransformRejection> rejections = new ArrayList<>();
        for (ArgPoint point : points) {
            Optional<Instruction> instruction = facts.instruction(point.instructionIndex());
            if (instruction.isEmpty()) {
                rejections.add(refuse(plan, TransformRejectionCode.ARG_POINT_UNMATCHED,
                        "注入点 #" + point.instructionIndex() + " 超出方法 " + plan.targetSelector() + " 的指令范围"));
                continue;
            }
            Attempt attempt = rewriteOf(plan, point, instruction.get(), handler);
            if (attempt.rejection().isPresent()) {
                rejections.add(attempt.rejection().get());
                continue;
            }
            rewrites.put(point.instructionIndex(), attempt.rewrite().orElseThrow());
        }
        if (!rejections.isEmpty()) {
            return new TransformResult.Rejected(rejections);
        }
        FrameHierarchy hierarchy = new FrameHierarchy(classTable);
        ClassWriter writer = hierarchy.writer();
        new ClassReader(hostBytes).accept(
                new RewritingClassVisitor(writer, plan, facts.method().get().descriptor(),
                        facts.method().get().isStatic(), facts.method().get().maxLocals(), rewrites),
                ClassReader.EXPAND_FRAMES);
        // 算不出层级是返回值不是异常：那种情况下这一份字节码必须丢掉，
        // 绝不能带着内部退回的 Object 交出去（那等于替我们编了一个父类）。
        String frameFailure = hierarchy.frameFailure().orElse("");
        if (!frameFailure.isEmpty()) {
            return rejected(plan, TransformRejectionCode.FRAME_HIERARCHY_UNRESOLVED, frameFailure);
        }
        // 一处注入点一条写入点记录：此前这里只产出 points.get(0) 那一条，而选择文本写着「改写 N 处」——
        // 同一行里两个数打架，读者信的 applied 恰恰是错的那个：三处真的改写会读成一，而「一处都没写成」
        // 与「一处写成」在报表上长得一样。少算比多算贵，因为 applied 是我们「注入了」的主要凭据。
        List<TransformSite> sites = new ArrayList<>(points.size());
        for (int i = 0; i < points.size(); i++) {
            ArgPoint point = points.get(i);
            sites.add(new TransformSite(
                    kindOf(plan.kind()), plan.at().kind(), plan.targetClass(), plan.targetSelector(),
                    Optional.empty(), i, "@" + plan.annotation() + " 改写第 " + i + " 处：" + point.match()));
        }
        return new TransformResult.Transformed(writer.toByteArray(), sites);
    }

    /**
     * 计划种类 → 台账与报表里的注入种类。
     *
     * <p>此前这里写死 {@code InjectionKind.MODIFY_ARG}：{@code @ModifyVariable} 落地之后，台账那一行也声称
     * 自己是一次「改实参」，按注解聚合的报表于是把两类注入并成一类——查错查不到注解上去。
     */
    private static InjectionKind kindOf(ArgKind kind) {
        return switch (kind) {
            case MODIFY_ARG -> InjectionKind.MODIFY_ARG;
            case MODIFY_VARIABLE -> InjectionKind.MODIFY_VARIABLE;
            case MODIFY_ARGS -> throw new IllegalStateException(
                    "@ModifyArgs 在 rewriteOf 里已经被拒（KIND_UNSUPPORTED），走到产出站点说明那条判据被绕过了");
        };
    }

    /** {@link #rewriteOf} 的结果：要么一处改写，要么一条拒绝——两者必居其一，不会两边都空。 */
    private record Attempt(Optional<Rewrite> rewrite, Optional<TransformRejection> rejection) {}

    private static Attempt rewriteOf(ArgPlan plan, ArgPoint point, Instruction instruction, HandlerMethod handler) {
        Type rewritten;
        if (plan.kind() == ArgKind.MODIFY_VARIABLE) {
            // INVOKE_ASSIGN / JUMP 这两类注入点上没有「被存的那一格」可比对：落点可能正好落在一条
            // ILOAD 上，按 LOAD 的语义改就成了「读出来改一改又丢掉」，局部变量本身没更新。所以这两类
            // 一律走 LOCAL（读槽—过处理器—写回），判据是注入点种类而不是落点指令的操作码。
            boolean localPoint = plan.at().kind() == dev.unimute.inject.AtKind.INVOKE_ASSIGN
                    || plan.at().kind() == dev.unimute.inject.AtKind.JUMP;
            if (localPoint || (!instruction.isStore() && !instruction.isLoad())) {
                // 非 STORE/LOAD 的注入点（INVOKE_ASSIGN / JUMP）：变量由 LocalVariableTable 定位，
                // 值不在栈上，按槽位读—过处理器—写回。上游 ModifyVariableInjector 正是这样：它靠
                // LocalVariableDiscriminator 读注入点处的 LVT 快照找变量，不靠那一条 store。
                if (point.variableSlot().isEmpty()) {
                    return fail(plan, "@ModifyVariable 在非 STORE/LOAD 注入点上没有定位到槽位："
                            + point.describe());
                }
                Type capture = plan.handler().parameters()[0];
                if (!capture.equals(Type.getType("V")) && plan.handler().parameters().length > 0) {
                    return shape(plan, point, instruction, handler, capture, Placement.LOCAL,
                            point.variableSlot().getAsInt());
                }
                return fail(plan, "@ModifyVariable 的处理器没有捕获类型：" + plan.handler().member());
            }
            if (point.variableSlot().isEmpty() || point.variableSlot().getAsInt() != instruction.varIndex()) {
                return fail(plan, "@ModifyVariable 的槽位与第 " + point.instructionIndex() + " 条指令对不上："
                        + point.describe());
            }
            Optional<Type> slotType = typeOfSlotOpcode(instruction.opcode());
            if (slotType.isEmpty()) {
                return fail(plan, "第 " + point.instructionIndex() + " 条指令 " + instruction.describe()
                        + " 不是本变换承载的存/取指令");
            }
            rewritten = slotType.get();
            return shape(plan, point, instruction, handler, rewritten,
                    instruction.isStore() ? Placement.BEFORE : Placement.AFTER, -1);
        }
        if (plan.kind() == ArgKind.MODIFY_ARGS) {
            // @ModifyArgs 改的是<b>整组</b>实参：处理器收一个 Args 载体，我们把那一组包进去让它改。
            // 本变换只承载「改单个实参」，所以这是我们的能力缺口，不是模组写错。此前它掉进下面
            // @ModifyArg 那条路，因为 MODIFY_ARGS 的注入点没有实参序号，被报成
            // 「@ModifyArg 没有确定要改第几个实参」——理由指着 @ModifyArg，模组作者会去改一个他根本没写的注解。
            return new Attempt(Optional.empty(),
                    Optional.of(refuse(plan, TransformRejectionCode.KIND_UNSUPPORTED,
                            "@ModifyArgs 要改写一次调用的整组实参（处理器收 "
                                    + "org.spongepowered.asm.mixin.injection.invoke.arg.Args 载体），"
                                    + "本变换只承载改单个实参；缺的是我们的能力，不是模组写错")));
        }
        if (!instruction.isMethodCall()) {
            return fail(plan, "@ModifyArg 的注入点必须是方法调用，而第 " + point.instructionIndex()
                    + " 条指令是 " + instruction.describe());
        }
        if (point.argumentIndex().isEmpty()) {
            return fail(plan, "@ModifyArg 没有确定要改第几个实参：" + point.describe());
        }
        List<Type> operands = operandsOf(instruction);
        int index = point.argumentIndex().getAsInt();
        if (index < 0 || index >= operands.size()) {
            return fail(plan, "第 " + point.instructionIndex() + " 条指令只有 " + operands.size()
                    + " 个操作数，实参序号 " + index + " 越界");
        }
        rewritten = operands.get(index);
        return shape(plan, point, instruction, handler, rewritten, Placement.INVOKE, index);
    }

    private static Attempt shape(
            ArgPlan plan, ArgPoint point, Instruction instruction, HandlerMethod handler, Type rewritten,
            Placement placement, int operandIndex) {
        String expected = "(" + rewritten.getDescriptor() + ")" + rewritten.getDescriptor();
        if (!expected.equals(handler.descriptor())) {
            return fail(plan, "处理器 " + handler.name() + handler.descriptor() + " 与被改写的那一格类型不符："
                    + "第 " + point.instructionIndex() + " 条指令上需要 " + expected);
        }
        int localSlot = placement == Placement.LOCAL ? operandIndex : -1;
        return new Attempt(
                Optional.of(new Rewrite(instruction, rewritten, handler, placement,
                        placement == Placement.LOCAL ? -1 : operandIndex, localSlot)),
                Optional.empty());
    }

    private static Attempt fail(ArgPlan plan, String reason) {
        return new Attempt(Optional.empty(),
                Optional.of(refuse(plan, TransformRejectionCode.ARG_HANDLER_DESCRIPTOR_MISMATCH, reason)));
    }

    /** {@code STORE}/{@code LOAD} 指令携带的值的类型；不是存/取指令时为空。 */
    private static Optional<Type> typeOfSlotOpcode(int opcode) {
        if (opcode == Opcodes.ISTORE || opcode == Opcodes.ILOAD) {
            return Optional.of(Type.INT_TYPE);
        }
        if (opcode == Opcodes.LSTORE || opcode == Opcodes.LLOAD) {
            return Optional.of(Type.LONG_TYPE);
        }
        if (opcode == Opcodes.FSTORE || opcode == Opcodes.FLOAD) {
            return Optional.of(Type.FLOAT_TYPE);
        }
        if (opcode == Opcodes.DSTORE || opcode == Opcodes.DLOAD) {
            return Optional.of(Type.DOUBLE_TYPE);
        }
        if (opcode == Opcodes.ASTORE || opcode == Opcodes.ALOAD) {
            return Optional.of(Type.getObjectType("java/lang/Object"));
        }
        return Optional.empty();
    }

    /** 被调用这一次在栈上的操作数形状：实例调用先有接收者，再逐位实参。 */
    private static List<Type> operandsOf(Instruction instruction) {
        List<Type> operands = new ArrayList<>();
        if (instruction.opcode() != Opcodes.INVOKESTATIC) {
            operands.add(Type.getObjectType(instruction.owner()));
        }
        operands.addAll(List.of(Type.getArgumentTypes(instruction.descriptor())));
        return List.copyOf(operands);
    }

    private static TransformResult rejected(ArgPlan plan, TransformRejectionCode code, String reason) {
        return new TransformResult.Rejected(List.of(refuse(plan, code, reason)));
    }

    private static TransformRejection refuse(ArgPlan plan, TransformRejectionCode code, String reason) {
        return new TransformRejection(code, plan.targetClass(), plan.targetSelector(), plan.handler().member(), reason);
    }

    /** 处理器插在原指令的哪一侧。 */
    /**
     * 处理器插在哪里，以及那一刻被改的值在哪。
     *
     * <p>{@code BEFORE}/{@code AFTER} 是 {@code STORE}/{@code LOAD} 的两种：值还在栈顶、或刚出槽；
     * {@code INVOKE} 是实参（值夹在整条调用的操作数里）；{@code LOCAL} 是「值既不在栈上也不在这一次
     * 存取上」——{@code @ModifyVariable(at=INVOKE_ASSIGN|JUMP)} 落在赋值之后或跳转指令上，那里要按槽位
     * 读一次、过处理器、写回去。
     */
    private enum Placement { BEFORE, AFTER, INVOKE, LOCAL }

    /**
     * 一处改写：原指令、被改写那一格的类型、处理器、插入位置、以及那一格在操作数里的序号。
     *
     * <p>{@code operandIndex} 只对 {@code INVOKE} 有意义（实参在栈上的第几格），STORE/LOAD 上记 -1。
     */
    private record Rewrite(
            Instruction instruction, Type type, HandlerMethod handler, Placement placement, int operandIndex,
            int localSlot) {}

    /** 目标方法里的一条指令（只留本变换用得着的字段）。 */
    private record Instruction(int index, int opcode, String owner, String name, String descriptor, int varIndex) {

        boolean isMethodCall() {
            return opcode == Opcodes.INVOKEVIRTUAL || opcode == Opcodes.INVOKESPECIAL
                    || opcode == Opcodes.INVOKESTATIC || opcode == Opcodes.INVOKEINTERFACE;
        }

        boolean isStore() {
            return opcode == Opcodes.ISTORE || opcode == Opcodes.LSTORE || opcode == Opcodes.FSTORE
                    || opcode == Opcodes.DSTORE || opcode == Opcodes.ASTORE;
        }

        boolean isLoad() {
            return opcode == Opcodes.ILOAD || opcode == Opcodes.LLOAD || opcode == Opcodes.FLOAD
                    || opcode == Opcodes.DLOAD || opcode == Opcodes.ALOAD;
        }

        String describe() {
            if (isMethodCall()) {
                return "L" + owner + ";" + name + descriptor;
            }
            return "opcode=" + opcode + " slot=" + varIndex;
        }
    }

    /** 目标方法：访问标志、描述符、逐条指令。 */
    private record MethodFacts(Optional<MethodShape> method, Map<Integer, Instruction> instructions) {

        Optional<Instruction> instruction(int index) {
            return Optional.ofNullable(instructions.get(index));
        }

        static MethodFacts of(byte[] bytes, ArgPlan plan) {
            Map<Integer, Instruction> instructions = new LinkedHashMap<>();
            MethodShape[] shape = {null};
            int[] declaredMaxLocals = {0};
            new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public MethodVisitor visitMethod(
                        int access, String name, String descriptor, String signature, String[] exceptions) {
                    if (!name.equals(plan.targetMethod()) || !descriptor.equals(plan.targetDescriptor())) {
                        return null;
                    }
                    shape[0] = new MethodShape(access, descriptor, 0);
                    return new MethodVisitor(Opcodes.ASM9) {
                        private int index;

                        @Override
                        public void visitMaxs(int maxStack, int maxLocals) {
                            declaredMaxLocals[0] = maxLocals;
                        }

                        @Override
                        public void visitInsn(int opcode) {
                            index++;
                        }

                        @Override
                        public void visitIntInsn(int opcode, int operand) {
                            index++;
                        }

                        @Override
                        public void visitVarInsn(int opcode, int varIndex) {
                            instructions.put(index,
                                    new Instruction(index, opcode, null, null, null, varIndex));
                            index++;
                        }

                        @Override
                        public void visitTypeInsn(int opcode, String type) {
                            index++;
                        }

                        @Override
                        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
                            index++;
                        }

                        @Override
                        public void visitMethodInsn(
                                int opcode, String owner, String name, String descriptor, boolean isInterface) {
                            instructions.put(index,
                                    new Instruction(index, opcode, owner, name, descriptor, -1));
                            index++;
                        }

                        @Override
                        public void visitInvokeDynamicInsn(
                                String name, String descriptor, org.objectweb.asm.Handle handle,
                                Object... arguments) {
                            index++;
                        }

                        @Override
                        public void visitJumpInsn(int opcode, Label label) {
                            index++;
                        }

                        @Override
                        public void visitLdcInsn(Object value) {
                            index++;
                        }

                        @Override
                        public void visitIincInsn(int varIndex, int increment) {
                            index++;
                        }

                        @Override
                        public void visitTableSwitchInsn(int min, int max, Label dflt, Label... labels) {
                            index++;
                        }

                        @Override
                        public void visitLookupSwitchInsn(Label dflt, int[] keys, Label[] labels) {
                            index++;
                        }

                        @Override
                        public void visitMultiANewArrayInsn(String descriptor, int numDimensions) {
                            index++;
                        }
                    };
                }
            }, 0);
            return new MethodFacts(shape[0] == null
                    ? Optional.empty()
                    : Optional.of(new MethodShape(shape[0].access(), shape[0].descriptor(), declaredMaxLocals[0])),
                    instructions);
        }
    }

    /** 目标方法的访问标志、描述符与它自己声明的 {@code max_locals}：搬运临时槽的起点要靠这三样算。 */
    private record MethodShape(int access, String descriptor, int maxLocals) {

        boolean isStatic() {
            return (access & Opcodes.ACC_STATIC) != 0;
        }
    }

    private static final class RewritingClassVisitor extends ClassVisitor {

        private final ArgPlan plan;
        private final String methodDescriptor;
        private final boolean staticMethod;
        private final int maxLocals;
        private final Map<Integer, Rewrite> rewrites;

        private RewritingClassVisitor(
                ClassVisitor delegate, ArgPlan plan, String methodDescriptor, boolean staticMethod,
                int maxLocals, Map<Integer, Rewrite> rewrites) {
            super(Opcodes.ASM9, delegate);
            this.plan = plan;
            this.methodDescriptor = methodDescriptor;
            this.staticMethod = staticMethod;
            this.maxLocals = maxLocals;
            this.rewrites = rewrites;
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            MethodVisitor plain = super.visitMethod(access, name, descriptor, signature, exceptions);
            if (plain == null || !name.equals(plan.targetMethod()) || !descriptor.equals(plan.targetDescriptor())) {
                return plain;
            }
            return new RewritingMethodVisitor(plain, rewrites, methodDescriptor, staticMethod, maxLocals);
        }
    }

    /** 按指令序号在写入流里插入处理器调用；序号的计数方式与 {@link MethodCode} 的扫描一致。 */
    private static final class RewritingMethodVisitor extends MethodVisitor {

        private final Map<Integer, Rewrite> rewrites;
        private final String methodDescriptor;
        private final boolean staticMethod;
        private final int maxLocals;
        private int index;

        private RewritingMethodVisitor(
                MethodVisitor delegate, Map<Integer, Rewrite> rewrites, String methodDescriptor,
                boolean staticMethod, int maxLocals) {
            super(Opcodes.ASM9, delegate);
            this.rewrites = rewrites;
            this.methodDescriptor = methodDescriptor;
            this.staticMethod = staticMethod;
            this.maxLocals = maxLocals;
        }

        /** 原指令之前该做的事：{@code STORE} 与 {@code INVOKE} 都要在被改的值上过一次处理器。 */
        private void before() {
            Rewrite rewrite = rewrites.get(index);
            if (rewrite != null && rewrite.placement() != Placement.AFTER) {
                emitThroughHandler(rewrite);
            }
            index++;
        }

        /** 原指令之后该做的事：{@code LOAD} 出来的值再上一次处理器。 */
        private void after() {
            Rewrite rewrite = rewrites.get(index - 1);
            if (rewrite != null && rewrite.placement() == Placement.AFTER) {
                emitThroughHandler(rewrite);
            }
        }

        /**
         * 把要改的值搬进临时槽、必要时压 {@code this}、再按原顺序压回——轮到被改的那一格时先过处理器。
         *
         * <p>{@code INVOKE} 要搬整条调用的操作数（被改的那一格夹在中间，不搬就没法在它下面压 {@code this}）；
         * {@code STORE}/{@code LOAD} 只搬那一格。两种形态共用同一段搬运，槽位分配也共用一条规则。
         */
        private void emitThroughHandler(Rewrite rewrite) {
            if (rewrite.placement() == Placement.LOCAL) {
                // 值不在栈上：按槽位读一次、过处理器、写回同一个槽。
                mv.visitVarInsn(rewrite.type().getOpcode(Opcodes.ILOAD), rewrite.localSlot());
                if (rewrite.handler().needsReceiver()) {
                    throw new IllegalStateException("LOCAL 形态的处理器还没实现接收者形参："
                            + rewrite.handler().name() + rewrite.handler().descriptor());
                }
                emitHandler(rewrite);
                mv.visitVarInsn(rewrite.type().getOpcode(Opcodes.ISTORE), rewrite.localSlot());
                return;
            }
            List<Type> transported = rewrite.placement() == Placement.INVOKE
                    ? operandsOf(rewrite.instruction())
                    : List.of(rewrite.type());
            StackSpill spill = StackSpill.of(
                    transported, StackSpill.firstFreeSlot(methodDescriptor, staticMethod, maxLocals));
            spill.store(mv);
            if (rewrite.handler().needsReceiver()) {
                mv.visitVarInsn(Opcodes.ALOAD, 0);
            }
            if (rewrite.placement() == Placement.INVOKE) {
                for (int slot = 0; slot < transported.size(); slot++) {
                    mv.visitVarInsn(transported.get(slot).getOpcode(Opcodes.ILOAD), firstSlotOf(transported, slot));
                    if (slot == rewrite.operandIndex()) {
                        emitHandler(rewrite);
                    }
                }
                return;
            }
            spill.load(mv);
            emitHandler(rewrite);
        }

        private void emitHandler(Rewrite rewrite) {
            HandlerMethod handler = rewrite.handler();
            if (handler.isStatic()) {
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, handler.owner(), handler.name(), handler.descriptor(),
                        handler.ownerIsInterface());
                return;
            }
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, handler.owner(), handler.name(), handler.descriptor(), false);
        }

        /** 搬运后第 {@code slot} 格所在的局部变量槽（{@code long}/{@code double} 占两格）。 */
        private int firstSlotOf(List<Type> operands, int slot) {
            int start = StackSpill.firstFreeSlot(methodDescriptor, staticMethod, maxLocals);
            for (int i = 0; i < slot; i++) {
                start += operands.get(i).getSize();
            }
            return start;
        }

        @Override
        public void visitInsn(int opcode) {
            before();
            super.visitInsn(opcode);
            after();
        }

        @Override
        public void visitIntInsn(int opcode, int operand) {
            before();
            super.visitIntInsn(opcode, operand);
            after();
        }

        @Override
        public void visitVarInsn(int opcode, int varIndex) {
            before();
            super.visitVarInsn(opcode, varIndex);
            after();
        }

        @Override
        public void visitTypeInsn(int opcode, String type) {
            before();
            super.visitTypeInsn(opcode, type);
            after();
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            before();
            super.visitFieldInsn(opcode, owner, name, descriptor);
            after();
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            before();
            super.visitMethodInsn(opcode, owner, name, descriptor, isInterface);
            after();
        }

        @Override
        public void visitInvokeDynamicInsn(
                String name, String descriptor, org.objectweb.asm.Handle handle, Object... arguments) {
            before();
            super.visitInvokeDynamicInsn(name, descriptor, handle, arguments);
            after();
        }

        @Override
        public void visitJumpInsn(int opcode, Label label) {
            before();
            super.visitJumpInsn(opcode, label);
            after();
        }

        @Override
        public void visitLdcInsn(Object value) {
            before();
            super.visitLdcInsn(value);
            after();
        }

        @Override
        public void visitIincInsn(int varIndex, int increment) {
            before();
            super.visitIincInsn(varIndex, increment);
            after();
        }

        @Override
        public void visitTableSwitchInsn(int min, int max, Label dflt, Label... labels) {
            before();
            super.visitTableSwitchInsn(min, max, dflt, labels);
            after();
        }

        @Override
        public void visitLookupSwitchInsn(Label dflt, int[] keys, Label[] labels) {
            before();
            super.visitLookupSwitchInsn(dflt, keys, labels);
            after();
        }

        @Override
        public void visitMultiANewArrayInsn(String descriptor, int numDimensions) {
            before();
            super.visitMultiANewArrayInsn(descriptor, numDimensions);
            after();
        }
    }
}
