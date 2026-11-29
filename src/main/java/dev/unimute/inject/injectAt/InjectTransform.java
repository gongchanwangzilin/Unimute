package dev.unimute.inject.injectAt;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.InjectionKind;
import dev.unimute.inject.InjectionPlan;
import dev.unimute.inject.InjectionPoint;
import dev.unimute.inject.arg.ArgAt;
import dev.unimute.inject.arg.Slice;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * {@code @Inject} 的字节码落地：把计划里的处理器调用写进宿主方法。
 *
 * <p>支持 {@code HEAD}、{@code RETURN}、{@code TAIL}、{@code INVOKE} 四个注入点，处理器必须是 {@code ()V}：
 *
 * <ul>
 *   <li>{@code HEAD} —— 在可搜索区间（没有 slice 时是整方法）的第一条指令前插入；</li>
 *   <li>{@code RETURN} —— 在区间内每一条 {@code xRETURN} 前插入；</li>
 *   <li>{@code TAIL} —— 在区间内最后一条 {@code xRETURN} 前插入；区间里没有 return 时落在区间最后一条指令前；</li>
 *   <li>{@code INVOKE} —— 在区间内匹配 {@code at.target} 的调用指令前插入；owner 不按包名过滤。</li>
 * </ul>
 *
 * <p>插入的都是无参调用：静态处理器是 {@code INVOKESTATIC}，实例处理器是 {@code ALOAD 0} +
 * {@code INVOKESPECIAL}（处理器已由 {@link MixinMerge} 合入宿主）。两种形态都不消耗参数、不产出返回值，
 * 所以原有栈帧表继续成立，输出用 {@code ClassWriter(0)} 原样搬运；实例形态多压一次 {@code this}，
 * 只把这条方法的 {@code max_stack} 抬一。
 *
 * <p>{@code @Slice} 在这里真求值：区间由 {@link InstructionRange} 在绝对指令序号上算出，查询与 {@code ordinal}
 * 都在区间内计数，落点也按绝对序号写入。区间端点匹配不到、或下界大于上界时带码拒绝——不会退化成全方法，
 * 也不会悄悄落到区间外的指令上。
 *
 * <p>一条计划落不下去，整类不产出字节码（{@link TransformResult.Rejected}）：不做部分变换。
 */
public final class InjectTransform {

    private InjectTransform() {}

    /**
     * 把 {@code @Inject} 计划写进宿主类字节码。
     *
     * @param hostBytes 宿主类字节码
     * @param plans     注入计划；只有 {@code INJECT} 计划由本变换器承担
     * @param handlers  处理器表，用来核对处理器存在、static 且对宿主可见
     */
    public static TransformResult apply(byte[] hostBytes, List<InjectionPlan> plans, HandlerLookup handlers) {
        Objects.requireNonNull(hostBytes, "hostBytes");
        Objects.requireNonNull(plans, "plans");
        Objects.requireNonNull(handlers, "handlers");
        ClassReader reader;
        try {
            reader = new ClassReader(hostBytes);
        } catch (RuntimeException malformed) {
            return refuseUnreadableHost(malformed);
        }
        HostScan scan = HostScan.of(reader, watchedTargets(plans));
        List<TransformRejection> rejections = new ArrayList<>();
        List<PlannedSite> planned = new ArrayList<>();
        for (InjectionPlan plan : plans) {
            resolvePlan(scan, plan, handlers, planned, rejections);
        }
        if (!rejections.isEmpty()) {
            return new TransformResult.Rejected(rejections);
        }
        Map<String, List<PlannedSite>> byMember = new TreeMap<>();
        for (PlannedSite site : planned) {
            byMember.computeIfAbsent(site.site().member(), unused -> new ArrayList<>()).add(site);
        }
        ClassWriter writer = new ClassWriter(0);
        reader.accept(new InjectingClassVisitor(writer, byMember), 0);
        List<TransformSite> sites = new ArrayList<>();
        for (PlannedSite site : planned) {
            sites.add(site.site());
        }
        return new TransformResult.Transformed(writer.toByteArray(), sites);
    }

    private static void resolvePlan(
            HostScan scan,
            InjectionPlan plan,
            HandlerLookup handlers,
            List<PlannedSite> planned,
            List<TransformRejection> sink) {
        if (plan.kind() != InjectionKind.INJECT) {
            sink.add(refuse(plan, TransformRejectionCode.KIND_UNSUPPORTED,
                    "@Inject 变换只承担 INJECT 计划，收到 " + plan.kind() + "；@Redirect 计划交给 RedirectTransform"));
            return;
        }
        if (!plan.targetClass().equals(scan.className())) {
            sink.add(refuse(plan, TransformRejectionCode.TARGET_CLASS_MISMATCH,
                    "计划目标是 " + plan.targetClass() + "，正在变换的类却是 " + scan.className()));
            return;
        }
        Optional<HostScan.MethodFacts> facts = scan.method(plan.targetMethod(), plan.targetDescriptor());
        if (facts.isEmpty()) {
            sink.add(refuse(plan, TransformRejectionCode.TARGET_METHOD_ABSENT_IN_CLASS,
                    "宿主类 " + scan.className() + " 的字节码里没有声明 " + plan.targetSelector()));
            return;
        }
        Optional<InjectionPoint> at = plan.at();
        if (at.isEmpty()) {
            sink.add(refuse(plan, TransformRejectionCode.AT_MISSING,
                    "@Inject 计划没有注入点；变换层同样不推断 HEAD 默认值"));
            return;
        }
        Optional<HandlerMethod> handler = HandlerLookup.resolve(handlers, plan, scan.className(), true, sink);
        if (handler.isPresent()) {
            insert(plan, at.get(), facts.get(), handler.get(), planned, sink);
        }
    }

    private static void insert(
            InjectionPlan plan,
            InjectionPoint at,
            HostScan.MethodFacts facts,
            HandlerMethod handler,
            List<PlannedSite> planned,
            List<TransformRejection> sink) {
        if (handler.needsReceiver() && facts.isStatic()) {
            sink.add(refuse(plan, TransformRejectionCode.MERGE_INSTANCE_HANDLER_IN_STATIC_METHOD,
                    "目标方法 " + plan.targetSelector() + " 是 static，没有 this 可以传给实例处理器 "
                            + plan.handler()));
            return;
        }
        if (!"()V".equals(handler.descriptor())) {
            sink.add(refuse(plan, TransformRejectionCode.INJECT_HANDLER_SHAPE_UNSUPPORTED,
                    "v1 只把无参 void 处理器写进注入点，处理器 " + plan.handler()
                            + " 的描述符是 " + handler.descriptor() + "；搬运参数或返回值不在本变换器能力内"));
            return;
        }
        InstructionRange.Result range = InstructionRange.resolve(facts, plan.slice());
        if (range instanceof InstructionRange.Result.Failed failed) {
            sink.add(refuse(plan, failed.problem() == InstructionRange.Problem.REVERSED
                    ? TransformRejectionCode.SLICE_REVERSED
                    : TransformRejectionCode.SLICE_ENDPOINT_UNMATCHED, failed.detail()));
            return;
        }
        InstructionRange.Range window = ((InstructionRange.Result.Resolved) range).range();
        if (at.kind() == AtKind.INVOKE && at.target().flatMap(AtTarget::parse).isEmpty()) {
            sink.add(refuse(plan, TransformRejectionCode.AT_TARGET_MALFORMED,
                    "at.target=\"" + at.target().orElse("") + "\" 不是 L<owner>;<name><descriptor> 形态"));
            return;
        }
        List<HostScan.Instruction> candidates = candidates(at, facts, window);
        if (candidates.isEmpty()) {
            sink.add(refuse(plan, TransformRejectionCode.AT_TARGET_ABSENT_IN_METHOD,
                    "方法 " + plan.targetSelector() + " 的 " + describeWindow(plan, window) + " 里没有 "
                            + at.describe() + " 注入点可落"));
            return;
        }
        List<HostScan.Instruction> selected = select(candidates, at.ordinal(), plan, at, sink);
        for (int position = 0; position < selected.size(); position++) {
            HostScan.Instruction instruction = selected.get(position);
            int ordinal = candidates.indexOf(instruction);
            planned.add(new PlannedSite(
                    new TransformSite(InjectionKind.INJECT, at.kind(), plan.targetClass(), plan.targetSelector(),
                            at.target(), ordinal),
                    handler, instruction.index()));
        }
    }

    private static List<HostScan.Instruction> candidates(
            InjectionPoint at, HostScan.MethodFacts facts, InstructionRange.Range window) {
        List<HostScan.Instruction> inWindow = facts.within(window.from(), window.to());
        if (at.kind() == AtKind.HEAD) {
            return inWindow.isEmpty() ? List.of() : List.of(inWindow.get(0));
        }
        if (at.kind() == AtKind.TAIL) {
            List<HostScan.Instruction> matched = new ArrayList<>();
            for (HostScan.Instruction instruction : inWindow) {
                if (isReturn(instruction)) {
                    matched.add(instruction);
                }
            }
            if (!matched.isEmpty()) {
                return List.of(matched.get(matched.size() - 1));
            }
            return inWindow.isEmpty() ? List.of() : List.of(inWindow.get(inWindow.size() - 1));
        }
        if (at.kind() == AtKind.RETURN) {
            List<HostScan.Instruction> matched = new ArrayList<>();
            for (HostScan.Instruction instruction : inWindow) {
                if (isReturn(instruction)) {
                    matched.add(instruction);
                }
            }
            return matched;
        }
        if (at.kind() == AtKind.INVOKE) {
            List<HostScan.Instruction> matched = new ArrayList<>();
            at.target().flatMap(AtTarget::parse).ifPresent(target -> {
                String key = target.describe();
                for (HostScan.Instruction instruction : inWindow) {
                    if (instruction.key().equals(key)) {
                        matched.add(instruction);
                    }
                }
            });
            return matched;
        }
        return List.of();
    }

    private static boolean isReturn(HostScan.Instruction instruction) {
        return instruction.opcode() >= Opcodes.IRETURN && instruction.opcode() <= Opcodes.RETURN;
    }

    private static String describeWindow(InjectionPlan plan, InstructionRange.Range window) {
        return plan.slice().map(slice -> slice.describe() + "（第 " + window.describe() + " 条指令）")
                .orElse("第 " + window.describe() + " 条指令");
    }

    /**
     * 按 {@code ordinal} 挑出命中。
     *
     * @param candidates 区间内的候选，按指令序
     * @return 选中的候选；口径不成立时向 {@code sink} 落一条拒绝并返回空列表
     */
    private static List<HostScan.Instruction> select(
            List<HostScan.Instruction> candidates,
            OptionalInt ordinal,
            InjectionPlan plan,
            InjectionPoint at,
            List<TransformRejection> sink) {
        if (ordinal.isEmpty()) {
            return candidates;
        }
        int wanted = ordinal.getAsInt();
        if (wanted < 0) {
            sink.add(refuse(plan, TransformRejectionCode.ORDINAL_NEGATIVE_UNSUPPORTED,
                    at.kind() + " 注入点的 ordinal=" + wanted + " 需要从尾部倒数，本变换器不实现这种语义"));
            return List.of();
        }
        if (wanted >= candidates.size()) {
            sink.add(refuse(plan, TransformRejectionCode.ORDINAL_OUT_OF_RANGE,
                    at.kind() + " 注入点在区间内只有 " + candidates.size() + " 处命中，ordinal=" + wanted
                            + " 超出范围"));
            return List.of();
        }
        return List.of(candidates.get(wanted));
    }

    /** 计划里所有要计数的 {@code at.target}（只取能解析的），一张扫描就把它们数清楚。 */
    private static Set<String> watchedTargets(List<InjectionPlan> plans) {
        Set<String> targets = new java.util.TreeSet<>();
        for (InjectionPlan plan : plans) {
            if (plan.kind() != InjectionKind.INJECT) {
                continue;
            }
            Optional<InjectionPoint> at = plan.at();
            if (at.isPresent() && at.get().kind() == AtKind.INVOKE) {
                at.get().target().flatMap(AtTarget::parse).ifPresent(target -> targets.add(target.describe()));
            }
            plan.slice().ifPresent(slice -> {
                collectWindowTargets(slice.from(), targets);
                collectWindowTargets(slice.to(), targets);
            });
        }
        return targets;
    }

    private static void collectWindowTargets(ArgAt at, Set<String> targets) {
        at.target().flatMap(target -> target.name().isPresent() && target.descriptor().startsWith("(")
                ? AtTarget.parse("L" + target.owner().orElse("") + ";" + target.name().get() + target.descriptor())
                : Optional.<AtTarget>empty())
                .ifPresent(target -> targets.add(target.describe()));
    }

    private static TransformResult refuseUnreadableHost(RuntimeException malformed) {
        return new TransformResult.Rejected(List.of(new TransformRejection(
                TransformRejectionCode.HOST_UNREADABLE,
                "<unreadable>",
                "<class>",
                "<none>",
                "class 字节码无法解析: " + malformed.getMessage())));
    }

    private static TransformRejection refuse(
            InjectionPlan plan, TransformRejectionCode code, String reason) {
        return new TransformRejection(
                code, plan.targetClass(), plan.targetSelector(), plan.handler(), reason);
    }

    /** 一处已判定可写的插入：写入点记录 + 处理器 + 目标指令的绝对序号。 */
    private record PlannedSite(TransformSite site, HandlerMethod handler, int instructionIndex) {}

    /** 只给已判定要改的方法挂上插入器，其余方法原样透传。 */
    private static final class InjectingClassVisitor extends ClassVisitor {

        private final Map<String, List<PlannedSite>> byMember;

        private InjectingClassVisitor(ClassVisitor delegate, Map<String, List<PlannedSite>> byMember) {
            super(Opcodes.ASM9, delegate);
            this.byMember = byMember;
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            MethodVisitor plain = super.visitMethod(access, name, descriptor, signature, exceptions);
            List<PlannedSite> planned = byMember.get(name + descriptor);
            if (planned == null) {
                return plain;
            }
            return new InjectingMethodVisitor(plain, planned);
        }
    }

    /**
     * 按<b>绝对指令序号</b>落处理器调用。
     *
     * <p>计数方式必须与 {@link HostScan} 完全一致：每访问一条真实指令序号加一，label/line/frame 不计。
     * "在第 N 条指令前插入"因此不需要按调用目标二次计数，也不会因为同一个调用出现多次而错位。
     */
    private static final class InjectingMethodVisitor extends MethodVisitor {

        private final Map<Integer, List<HandlerMethod>> byIndex = new TreeMap<>();
        private final boolean receiverSlot;
        private int index;

        private InjectingMethodVisitor(MethodVisitor delegate, List<PlannedSite> planned) {
            super(Opcodes.ASM9, delegate);
            boolean needsReceiver = false;
            for (PlannedSite site : planned) {
                byIndex.computeIfAbsent(site.instructionIndex(), unused -> new ArrayList<>()).add(site.handler());
                needsReceiver |= site.handler().needsReceiver();
            }
            this.receiverSlot = needsReceiver;
        }

        @Override
        public void visitMaxs(int maxStack, int maxLocals) {
            super.visitMaxs(receiverSlot ? maxStack + 1 : maxStack, maxLocals);
        }

        private void before() {
            List<HandlerMethod> handlers = byIndex.get(index);
            if (handlers != null) {
                for (HandlerMethod handler : handlers) {
                    handler.emitInvocation(mv);
                }
            }
            index++;
        }

        @Override
        public void visitInsn(int opcode) {
            before();
            super.visitInsn(opcode);
        }

        @Override
        public void visitIntInsn(int opcode, int operand) {
            before();
            super.visitIntInsn(opcode, operand);
        }

        @Override
        public void visitVarInsn(int opcode, int varIndex) {
            before();
            super.visitVarInsn(opcode, varIndex);
        }

        @Override
        public void visitTypeInsn(int opcode, String type) {
            before();
            super.visitTypeInsn(opcode, type);
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            before();
            super.visitFieldInsn(opcode, owner, name, descriptor);
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            before();
            super.visitMethodInsn(opcode, owner, name, descriptor, isInterface);
        }

        @Override
        public void visitInvokeDynamicInsn(String name, String descriptor, org.objectweb.asm.Handle handle,
                Object... arguments) {
            before();
            super.visitInvokeDynamicInsn(name, descriptor, handle, arguments);
        }

        @Override
        public void visitJumpInsn(int opcode, Label label) {
            before();
            super.visitJumpInsn(opcode, label);
        }

        @Override
        public void visitLdcInsn(Object value) {
            before();
            super.visitLdcInsn(value);
        }

        @Override
        public void visitIincInsn(int varIndex, int increment) {
            before();
            super.visitIincInsn(varIndex, increment);
        }

        @Override
        public void visitTableSwitchInsn(int min, int max, Label defaultLabel, Label... labels) {
            before();
            super.visitTableSwitchInsn(min, max, defaultLabel, labels);
        }

        @Override
        public void visitLookupSwitchInsn(Label defaultLabel, int[] keys, Label[] labels) {
            before();
            super.visitLookupSwitchInsn(defaultLabel, keys, labels);
        }

        @Override
        public void visitMultiANewArrayInsn(String descriptor, int numDimensions) {
            before();
            super.visitMultiANewArrayInsn(descriptor, numDimensions);
        }
    }
}
