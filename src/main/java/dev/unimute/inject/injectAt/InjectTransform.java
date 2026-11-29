package dev.unimute.inject.injectAt;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.InjectionKind;
import dev.unimute.inject.InjectionPlan;
import dev.unimute.inject.InjectionPoint;
import dev.unimute.inject.arg.ArgAt;
import dev.unimute.inject.arg.Slice;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Type;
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
    private static final String CALLBACK_INFO =
            "org/spongepowered/asm/mixin/injection/callback/CallbackInfo";
    private static final Type CALLBACK_INFO_TYPE = Type.getObjectType(CALLBACK_INFO);


    private InjectTransform() {}

    /**
     * 把 {@code @Inject} 计划写进宿主类字节码。
     *
     * @param hostBytes 宿主类字节码
     * @param plans     注入计划；只有 {@code INJECT} 计划由本变换器承担
     * @param handlers  处理器表，用来核对处理器存在、static 且对宿主可见
     */
    public static TransformResult apply(byte[] hostBytes, List<InjectionPlan> plans, HandlerLookup handlers) {
        return apply(hostBytes, plans, handlers, Map.of());
    }

    /**
     * 同 {@link #apply(byte[], List, HandlerLookup)}，但把<b>宿主整张类表</b>交给栈帧重算。
     *
     * <p>重算帧要算两个类型的公共父类，而宿主类（MC 自己的类）不在我们的 classpath 上，
     * 只能从这张表里查。表里查不到时再退回 classpath，两边都没有就带码拒绝——**不静默返回 Object**，
     * 那会把错误推迟到运行期变成 {@code VerifyError}，是最难查的一类。
     *
     * @param classTable 宿主类表：内部名 → class 字节码（可以为空，此时只退回 classpath）
     */
    public static TransformResult apply(
            byte[] hostBytes,
            List<InjectionPlan> plans,
            HandlerLookup handlers,
            Map<String, byte[]> classTable) {
        Objects.requireNonNull(hostBytes, "hostBytes");
        Objects.requireNonNull(plans, "plans");
        Objects.requireNonNull(handlers, "handlers");
        Objects.requireNonNull(classTable, "classTable");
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
        boolean needsFrames = planned.stream()
                .anyMatch(site -> site.callbackInfo() || site.capture() || site.cancellable());
        Map<String, Integer> locals = needsFrames ? maxLocalsOf(reader) : Map.of();
        Hierarchy hierarchy = new Hierarchy(classTable);
        ClassWriter writer = needsFrames ? new FrameComputingWriter(hierarchy) : new ClassWriter(0);
        try {
            reader.accept(new InjectingClassVisitor(writer, byMember, locals),
                    needsFrames ? ClassReader.EXPAND_FRAMES : 0);
        } catch (Hierarchy.Unresolved unresolved) {
            return refuseUnresolvedHierarchy(planned, unresolved);
        } catch (IllegalStateException unresolved) {
            return refuseUnresolvedHierarchy(planned, unresolved);
        }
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
        if ("<init>".equals(plan.targetMethod()) && at.kind() == AtKind.HEAD && handler.needsReceiver()) {
            sink.add(refuse(plan, TransformRejectionCode.INJECT_HEAD_IN_CONSTRUCTOR_UNSUPPORTED,
                    "构造器 " + plan.targetSelector() + " 的 HEAD 在 super()/this() 之前，this 还没有初始化，"
                            + "实例处理器 " + plan.handler() + " 拿不到合法接收者；"
                            + "改静态处理器或把注入点换成 RETURN（构造器里 this 已就绪）"));
            return;
        }
        Shape shape = shapeOf(plan, handler, at);
        if (shape.rejection().isPresent()) {
            sink.add(shape.rejection().get());
            return;
        }
        boolean callbackInfo = shape.callbackInfo();
        boolean capture = shape.capture();
        Type[] targetArgs = Type.getArgumentTypes(plan.targetDescriptor());
        if (plan.cancellable() && !Type.getReturnType(plan.targetDescriptor()).equals(Type.VOID_TYPE)) {
            sink.add(refuse(plan, TransformRejectionCode.CANCELLABLE_RETURN_VALUE_UNSUPPORTED,
                    "cancellable 落在有返回值的方法 " + plan.targetSelector()
                            + " 上：短路必须返回 CallbackInfoReturnable 的值，那条路径本变换器还没实现"));
            return;
        }

        InstructionRange.Result range = InstructionRange.resolve(facts, plan.slice());
        if (range instanceof InstructionRange.Result.Failed failed) {
            sink.add(refuse(plan, codeOf(failed.problem()), failed.detail()));
            return;
        }
        InstructionRange.Range window = ((InstructionRange.Result.Resolved) range).range();
        if (at.kind() == AtKind.INVOKE && at.target().flatMap(AtTarget::parse).isEmpty()) {
            sink.add(refuse(plan, TransformRejectionCode.AT_TARGET_MALFORMED,
                    "at.target=\"" + at.target().orElse("") + "\" 不是 L<owner>;<name><descriptor> 形态"));
            return;
        }
        if (at.kind() == AtKind.FIELD || at.kind() == AtKind.NEW
                || at.kind() == AtKind.STORE || at.kind() == AtKind.LOAD) {
            sink.add(refuse(plan, TransformRejectionCode.AT_KIND_UNSUPPORTED,
                    "@Inject 的注入点种类 " + at.kind() + " 本变换器还不解释（当前落地 HEAD/TAIL/RETURN/INVOKE）；"
                            + "缺的是我们的能力，不是目标不存在，所以不记成 AT_TARGET_ABSENT_IN_METHOD"));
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
            int landing = instruction.index() + at.shiftDelta();
            if (landing < 0 || landing >= facts.instructionCount()) {
                sink.add(refuse(plan, TransformRejectionCode.AT_SHIFT_OUT_OF_RANGE,
                        "匹配到的指令在第 " + instruction.index() + " 条，按 " + at.describe() + " 移动后是第 "
                                + landing + " 条，而方法 " + plan.targetSelector() + " 只有 "
                                + facts.instructionCount() + " 条指令"));
                continue;
            }
            planned.add(new PlannedSite(
                    new TransformSite(InjectionKind.INJECT, at.kind(), plan.targetClass(), plan.targetSelector(),
                            at.target(), ordinal, window.selection()),
                    handler, landing, callbackInfo, capture, targetArgs, facts.isStatic(),
                            plan.cancellable()));
        }
    }

    /** 处理器形状的判定结果：要不要 ci、要不要捕获目标形参、或者为什么拒。 */
    private record Shape(boolean callbackInfo, boolean capture, Optional<TransformRejection> rejection) {}

    /**
     * 结构化判定处理器形状：返回值必须是 void、最后一个形参是 {@code CallbackInfo}（要的话）、
     * 其余形参与目标方法逐位相等。**不做描述符字符串拼接比较**——那种判据会在垫片换名、
     * 或同一类型被不同方式引用时悄悄失效，而失效的表现是"处理器形状不支持"，看起来像模组的错。
     */
    private static Shape shapeOf(InjectionPlan plan, HandlerMethod handler, InjectionPoint at) {
        Type returnType = Type.getReturnType(handler.descriptor());
        if (!returnType.equals(Type.VOID_TYPE)) {
            return reject(plan, "处理器 " + plan.handler() + " 的返回值是 " + returnType.getClassName()
                    + "；@Inject 处理器必须是 void");
        }
        Type[] declared = Type.getArgumentTypes(handler.descriptor());
        boolean callbackInfo = declared.length > 0
                && CALLBACK_INFO_TYPE.equals(declared[declared.length - 1]);
        if (!callbackInfo && declared.length > 0) {
            return reject(plan, "处理器 " + plan.handler() + " 的最后一个形参是 "
                    + declared[declared.length - 1].getClassName()
                    + "，不是 CallbackInfo；支持 ()V、(CallbackInfo)V、(目标形参…, CallbackInfo)V 三种");
        }
        if (plan.cancellable() && !callbackInfo) {
            return reject(plan, "cancellable 的处理器 " + plan.handler()
                    + " 必须接收 CallbackInfo：短路要靠那个实例读状态");
        }
        Type[] captured = callbackInfo && declared.length > 1
                ? Arrays.copyOf(declared, declared.length - 1)
                : new Type[0];
        if (captured.length == 0) {
            return new Shape(callbackInfo, false, Optional.empty());
        }
        Type[] targetArgs = Type.getArgumentTypes(plan.targetDescriptor());
        if (captured.length != targetArgs.length) {
            return mismatch(plan, "处理器 " + plan.handler() + " 捕获 " + captured.length + " 个目标形参，"
                    + "目标方法 " + plan.targetSelector() + " 有 " + targetArgs.length + " 个");
        }
        for (int i = 0; i < targetArgs.length; i++) {
            if (!captured[i].equals(targetArgs[i])) {
                return mismatch(plan, "处理器 " + plan.handler() + " 捕获的第 " + (i + 1) + " 个形参是 "
                        + captured[i].getClassName() + "，目标方法 " + plan.targetSelector()
                        + " 的对应形参是 " + targetArgs[i].getClassName() + "；Mixin 语义要求逐位相等");
            }
        }
        if (at.kind() != AtKind.HEAD && at.kind() != AtKind.RETURN && at.kind() != AtKind.TAIL) {
            return new Shape(true, true, Optional.of(refuse(plan,
                    TransformRejectionCode.INJECT_CAPTURE_AT_NON_ENTRY_UNSUPPORTED,
                    "形参捕获落在 " + at.kind() + " 注入点上：那一刻目标形参还在操作数栈里、不在局部变量槽，"
                            + "本变换器只支持 HEAD/RETURN/TAIL 的形参捕获")));
        }
        return new Shape(true, true, Optional.empty());
    }

    private static Shape reject(InjectionPlan plan, String reason) {
        return new Shape(false, false, Optional.of(
                refuse(plan, TransformRejectionCode.INJECT_HANDLER_SHAPE_UNSUPPORTED, reason)));
    }

    private static Shape mismatch(InjectionPlan plan, String reason) {
        return new Shape(false, false, Optional.of(
                refuse(plan, TransformRejectionCode.INJECT_HANDLER_PARAMETERS_MISMATCH, reason)));
    }

    /** slice 求值失败的原因对应的拒绝码：三种原因不许并成一条，否则"不知道是哪一段"会被记成"匹配不到"。 */
    private static TransformRejectionCode codeOf(InstructionRange.Problem problem) {
        return switch (problem) {
            case REVERSED -> TransformRejectionCode.SLICE_REVERSED;
            case ENDPOINT_NOT_UNIQUE -> TransformRejectionCode.SLICE_ENDPOINT_NOT_UNIQUE;
            case ENDPOINT_UNMATCHED -> TransformRejectionCode.SLICE_ENDPOINT_UNMATCHED;
            case ENDPOINT_UNSUPPORTED -> TransformRejectionCode.MIXIN_SLICE_UNSUPPORTED;
        };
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
                    if (instruction.key().equals(key) && matchesOpcode(at, instruction)) {
                        matched.add(instruction);
                    }
                }
            });
            return matched;
        }
        return List.of();
    }

    /** {@code @At.opcode} 收窄：没写就是全收，写了只收那个操作码的指令。 */
    private static boolean matchesOpcode(InjectionPoint at, HostScan.Instruction instruction) {
        return at.opcode().isEmpty() || at.opcode().getAsInt() == instruction.opcode();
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

    /**
     * 每条方法原有的 {@code max_locals}：新注入的 {@code CallbackInfo} 槽位排在它之后，绝不与原有局部变量重叠。
     */
    private static Map<String, Integer> maxLocalsOf(ClassReader reader) {
        Map<String, Integer> found = new TreeMap<>();
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                String member = name + descriptor;
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitMaxs(int maxStack, int maxLocals) {
                        found.put(member, maxLocals);
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return found;
    }

    /**
     * 需要重算栈帧时用的 writer：公共父类优先按能加载到的类推断，加载不到就退到 {@code java/lang/Object}。
     *
     * <p>退到 {@code Object} 是保守方向——声明的类型比真实类型更宽，校验器不会因此判错；真正会让它出问题的是
     * 把两条不可合并的类型硬凑成一条具体类型，那是另一回事。这类输出仍然要过 {@code VerifyInjected} 的真加载核对。
     */
    private static final class FrameComputingWriter extends ClassWriter {

        private final Hierarchy hierarchy;

        private FrameComputingWriter(Hierarchy hierarchy) {
            super(ClassWriter.COMPUTE_FRAMES);
            this.hierarchy = hierarchy;
        }

        @Override
        protected String getCommonSuperClass(String first, String second) {
            return hierarchy.commonSuperClass(first, second);
        }
    }

    /**
     * 栈帧重算用的类型层级：先查宿主类表，再退回 classpath，两边都没有就抛 {@link Unresolved}。
     *
     * <p>为什么必须有表：渲染组与 MC 自己的父类链（{@code class_124 → class_3542 …}）不在我们的
     * classpath 上，只靠 {@code Class.forName} 必然解析不到，而结果是"我们算不出帧"——
     * 那不是模组的问题，是我们没把宿主表带进来。
     */
    private static final class Hierarchy {

        private final Map<String, byte[]> table;

        private Hierarchy(Map<String, byte[]> table) {
            this.table = table;
        }

        String commonSuperClass(String first, String second) {
            if (first.equals(second)) {
                return first;
            }
            if (first.startsWith("[") || second.startsWith("[")) {
                return "java/lang/Object";
            }
            if ("java/lang/Object".equals(first) || "java/lang/Object".equals(second)) {
                return "java/lang/Object";
            }
            Set<String> leftChain = chain(first);
            if (leftChain.contains(second)) {
                return second;
            }
            for (String candidate : chain(second)) {
                if (leftChain.contains(candidate)) {
                    return candidate;
                }
            }
            throw new Unresolved(first, second, "两条父链只有 java/lang/Object 相交");
        }

        /** 自身 + 父类链 + 所有接口（广度优先，去重）。链上任何一环解析不到就抛。 */
        private Set<String> chain(String internalName) {
            Set<String> seen = new LinkedHashSet<>();
            Deque<String> queue = new ArrayDeque<>();
            queue.add(internalName);
            while (!queue.isEmpty()) {
                String current = queue.removeFirst();
                if (!seen.add(current)) {
                    continue;
                }
                if ("java/lang/Object".equals(current)) {
                    continue;
                }
                Clazz clazz = resolve(current).orElseThrow(() -> new Unresolved(internalName, current,
                        "父链上的类型 " + current + " 在宿主类表与 classpath 里都没有"));
                if (clazz.superName() != null) {
                    queue.add(clazz.superName());
                }
                queue.addAll(clazz.interfaces());
            }
            return seen;
        }

        private Optional<Clazz> resolve(String internalName) {
            return Optional.ofNullable(table.get(internalName))
                    .or(() -> readFromClasspath(internalName))
                    .map(Hierarchy::parse);
        }

        private static Optional<byte[]> readFromClasspath(String internalName) {
            try (java.io.InputStream stream = Thread.currentThread().getContextClassLoader()
                    .getResourceAsStream(internalName + ".class")) {
                return Optional.ofNullable(stream).map(Hierarchy::readAll);
            } catch (java.io.IOException unreadable) {
                throw new Unresolved(internalName, internalName, "classpath 上的这段字节读不了: " + unreadable);
            }
        }

        private static byte[] readAll(java.io.InputStream stream) {
            try {
                return stream.readAllBytes();
            } catch (java.io.IOException unreadable) {
                throw new Unresolved("<classpath>", "<classpath>", "读 classpath 字节失败: " + unreadable);
            }
        }

        private static Clazz parse(byte[] bytes) {
            Clazz[] clazz = {null};
            new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public void visit(int version, int access, String name, String signature, String superName,
                        String[] interfaces) {
                    clazz[0] = new Clazz(superName, interfaces == null ? List.of() : List.of(interfaces));
                }
            }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return clazz[0];
        }

        private record Clazz(String superName, List<String> interfaces) {}

        /** 层级解析不到：带两个类名与断在哪一步，由 {@code apply} 转成带码拒绝。 */
        static final class Unresolved extends RuntimeException {

            private Unresolved(String left, String right, String reason) {
                super("栈帧重算解析不到类型层级：" + left + " / " + right + " —— " + reason);
            }
        }
    }

    private static TransformResult refuseUnresolvedHierarchy(
            List<PlannedSite> planned, RuntimeException unresolved) {
        List<TransformRejection> rejections = new ArrayList<>();
        for (PlannedSite site : planned) {
            rejections.add(new TransformRejection(TransformRejectionCode.FRAME_HIERARCHY_UNRESOLVED,
                    site.site().targetClass(), site.site().member(), "<handler>",
                    "这条注入要重算栈帧（要传 CallbackInfo 或按取消状态短路），但类型解析失败：" + unresolved.getMessage()
                            + "；不猜父类，宁可拒绝"));
        }
        return new TransformResult.Rejected(rejections);
    }

    private static TransformRejection refuse(
            InjectionPlan plan, TransformRejectionCode code, String reason) {
        return new TransformRejection(
                code, plan.targetClass(), plan.targetSelector(), plan.handler(), reason);
    }

    /**
     * 一处已判定可写的插入：写入点记录 + 处理器 + 目标指令的绝对序号 + 是否要把 {@code CallbackInfo}
     * 传进去 + 是否按 {@code isCancelled()} 短路。
     *
     * <p>两件事分开：真实模组的处理器绝大多数要 ci（哪怕不取消，也要读 {@code getReturnValue()} 之类），
     * 而只有 {@code cancellable=true} 才需要短路。把"要 ci"当成"要短路"会让一大批注入被误拒。
     */
    private record PlannedSite(
            TransformSite site,
            HandlerMethod handler,
            int instructionIndex,
            boolean callbackInfo,
            boolean capture,
            Type[] targetArgs,
            boolean targetIsStatic,
            boolean cancellable) {}

    /** 只给已判定要改的方法挂上插入器，其余方法原样透传。 */
    private static final class InjectingClassVisitor extends ClassVisitor {

        private final Map<String, List<PlannedSite>> byMember;
        private final Map<String, Integer> locals;

        private InjectingClassVisitor(
                ClassVisitor delegate, Map<String, List<PlannedSite>> byMember, Map<String, Integer> locals) {
            super(Opcodes.ASM9, delegate);
            this.byMember = byMember;
            this.locals = locals;
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            MethodVisitor plain = super.visitMethod(access, name, descriptor, signature, exceptions);
            List<PlannedSite> planned = byMember.get(name + descriptor);
            if (planned == null) {
                return plain;
            }
            return new InjectingMethodVisitor(plain, planned, locals.getOrDefault(name + descriptor, 0));
        }
    }

    /**
     * 按<b>绝对指令序号</b>落处理器调用。
     *
     * <p>计数方式必须与 {@link HostScan} 完全一致：每访问一条真实指令序号加一，label/line/frame 不计。
     * "在第 N 条指令前插入"因此不需要按调用目标二次计数，也不会因为同一个调用出现多次而错位。
     */
    private static final class InjectingMethodVisitor extends MethodVisitor {

        private final Map<Integer, List<PlannedSite>> byIndex = new TreeMap<>();
        private final boolean receiverSlot;
        private final int ciSlot;
        private int index;

        private InjectingMethodVisitor(MethodVisitor delegate, List<PlannedSite> planned, int firstFreeSlot) {
            super(Opcodes.ASM9, delegate);
            this.ciSlot = firstFreeSlot;
            boolean needsReceiver = false;
            for (PlannedSite site : planned) {
                byIndex.computeIfAbsent(site.instructionIndex(), unused -> new ArrayList<>()).add(site);
                needsReceiver |= site.handler().needsReceiver();
            }
            this.receiverSlot = needsReceiver;
        }

        @Override
        public void visitMaxs(int maxStack, int maxLocals) {
            super.visitMaxs(receiverSlot ? maxStack + 1 : maxStack, maxLocals);
        }

        private void before() {
            List<PlannedSite> sites = byIndex.get(index);
            if (sites != null) {
                for (PlannedSite site : sites) {
                    if (site.callbackInfo() || site.cancellable()) {
                        emitWithCallbackInfo(site);
                    } else {
                        site.handler().emitInvocation(mv);
                    }
                }
            }
            index++;
        }

        /**
         * 造 {@code CallbackInfo(method, cancellable)} → 调处理器；{@code cancellable} 为真时再按
         * {@code isCancelled()} 决定要不要立刻 {@code RETURN}。
         *
         * <p>这段代码新增了局部变量槽与跳转目标，原有 {@code StackMapTable} 不再成立，所以整类改由
         * {@link FrameComputingWriter} 重算栈帧；{@code ci} 放在原 {@code max_locals} 之后，不与任何原局部变量争槽。
         */
        /** 把目标方法的形参按局部变量槽顺序压回栈：HEAD/RETURN/TAIL 时它们就在槽里（实例方法从 1 开始）。 */
        private void loadTargetArguments(Type[] args, boolean targetIsStatic) {
            int slot = targetIsStatic ? 0 : 1;
            for (Type arg : args) {
                mv.visitVarInsn(arg.getOpcode(Opcodes.ILOAD), slot);
                slot += arg.getSize();
            }
        }

        private void emitWithCallbackInfo(PlannedSite site) {
            HandlerMethod handler = site.handler();
            mv.visitTypeInsn(Opcodes.NEW, CALLBACK_INFO);
            mv.visitInsn(Opcodes.DUP);
            mv.visitLdcInsn(site.site().member());
            mv.visitInsn(site.cancellable() ? Opcodes.ICONST_1 : Opcodes.ICONST_0);
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, CALLBACK_INFO, "<init>", "(Ljava/lang/String;Z)V", false);
            mv.visitVarInsn(Opcodes.ASTORE, ciSlot);
            if (!handler.isStatic()) {
                mv.visitVarInsn(Opcodes.ALOAD, 0);
            }
            if (site.capture()) {
                loadTargetArguments(site.targetArgs(), site.targetIsStatic());
            }
            mv.visitVarInsn(Opcodes.ALOAD, ciSlot);
            if (handler.isStatic()) {
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, handler.owner(), handler.name(),
                        handler.descriptor(), handler.ownerIsInterface());
            } else {
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, handler.owner(), handler.name(),
                        handler.descriptor(), false);
            }
            if (!site.cancellable()) {
                return;
            }
            Label continueLabel = new Label();
            mv.visitVarInsn(Opcodes.ALOAD, ciSlot);
            mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CALLBACK_INFO, "isCancelled", "()Z", false);
            mv.visitJumpInsn(Opcodes.IFEQ, continueLabel);
            mv.visitInsn(Opcodes.RETURN);
            mv.visitLabel(continueLabel);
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
