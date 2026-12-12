package dev.unimute.inject.injectAt;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.InjectionKind;
import dev.unimute.inject.InjectionPlan;
import dev.unimute.inject.InjectionPoint;
import dev.unimute.inject.LocalsCapture;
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
    private static final String CALLBACK_INFO_RETURNABLE =
            "org/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable";
    private static final Type CALLBACK_INFO_RETURNABLE_TYPE = Type.getObjectType(CALLBACK_INFO_RETURNABLE);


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
            resolvePlan(scan, plan, handlers, classTable, planned, rejections);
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
        Map<String, Integer> locals = needsFrames ? HostScan.maxLocals(reader) : Map.of();
        FrameHierarchy hierarchy = new FrameHierarchy(classTable);
        ClassWriter writer = needsFrames ? hierarchy.writer() : new ClassWriter(0);
        try {
            reader.accept(new InjectingClassVisitor(writer, byMember, locals),
                    needsFrames ? ClassReader.EXPAND_FRAMES : 0);
        } catch (IllegalStateException unresolved) {
            return refuseUnresolvedHierarchy(planned,
                    unresolved.getMessage() == null ? unresolved.toString() : unresolved.getMessage());
        }
        // 算不出层级走值通道，与 ArgTransform/RedirectTransform/OverwriteTransform 同一条处置：
        // 非空即丢掉这一份字节码并带 FRAME_HIERARCHY_UNRESOLVED 拒绝。
        String frameFailure = needsFrames ? hierarchy.frameFailure().orElse("") : "";
        if (!frameFailure.isEmpty()) {
            return refuseUnresolvedHierarchy(planned, frameFailure);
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
            Map<String, byte[]> classTable,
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
            insert(plan, at.get(), facts.get(), handler.get(), classTable, planned, sink);
        }
    }

    private static void insert(
            InjectionPlan plan,
            InjectionPoint at,
            HostScan.MethodFacts facts,
            HandlerMethod handler,
            Map<String, byte[]> classTable,
            List<PlannedSite> planned,
            List<TransformRejection> sink) {
        if ("<init>".equals(plan.targetMethod()) && at.kind() == AtKind.HEAD
                && (handler.needsReceiver() || declaresReceiverParameter(plan, handler))) {
            sink.add(refuse(plan, TransformRejectionCode.INJECT_HEAD_IN_CONSTRUCTOR_UNSUPPORTED,
                    "构造器 " + plan.targetSelector() + " 的 HEAD 在 super()/this() 之前，this 还没有初始化，"
                            + "实例处理器 " + plan.handler() + " 拿不到合法接收者；"
                            + "改静态处理器或把注入点换成 RETURN（构造器里 this 已就绪）"));
            return;
        }
        Shape shape = shapeOf(plan, handler, at, classTable);
        if (shape.rejection().isPresent()) {
            sink.add(shape.rejection().get());
            return;
        }
        if (facts.isStatic() && (handler.needsReceiver() || shape.explicitReceiver())) {
            sink.add(refuse(plan, TransformRejectionCode.MERGE_INSTANCE_HANDLER_IN_STATIC_METHOD,
                    "目标方法 " + plan.targetSelector() + " 是 static，没有 this 可以传给处理器 "
                            + plan.handler()));
            return;
        }
        boolean callbackInfo = shape.callbackInfo();
        boolean capture = shape.capture();
        Type[] targetArgs = Type.getArgumentTypes(plan.targetDescriptor());
        if (plan.cancellable() && !Type.getReturnType(plan.targetDescriptor()).equals(Type.VOID_TYPE)
                && !shape.returnable()) {
            sink.add(refuse(plan, TransformRejectionCode.CANCELLABLE_RETURN_VALUE_UNSUPPORTED,
                    "cancellable 落在有返回值的方法 " + plan.targetSelector() + " 上，而处理器 " + plan.handler()
                            + " 收的是 CallbackInfo：取消那一刻要从哪里取返回值？"
                            + "把处理器末参改成 CallbackInfoReturnable，取消时才有 getReturnValue 可读"));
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
        if (at.kind() == AtKind.STORE || at.kind() == AtKind.LOAD) {
            sink.add(refuse(plan, TransformRejectionCode.AT_KIND_UNSUPPORTED,
                    "@Inject 的注入点种类 " + at.kind() + " 本变换器还不解释（当前落地 HEAD/TAIL/RETURN/INVOKE/FIELD/NEW）；"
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
            int landing = at.kind() == AtKind.INVOKE_ASSIGN
                    ? assignmentLanding(facts, instruction.index()) + at.shiftDelta()
                    : instruction.index() + at.shiftDelta();
            if (landing < 0 || landing >= facts.instructionCount()) {
                // 上游 InjectionPoint.java:526-534：shift 把落点移出方法时**移除该落点并记一条消息**，
                // 不抛错。所以这里不许用硬拒绝码，只能记成「这一轮没落点」交给 require 判。
                sink.add(refuse(plan, TransformRejectionCode.AT_TARGET_ABSENT_IN_METHOD,
                        "匹配到的指令在第 " + instruction.index() + " 条，按 " + at.describe() + " 移动后是第 "
                                + landing + " 条，而方法 " + plan.targetSelector() + " 只有 "
                                + facts.instructionCount() + " 条指令"));
                continue;
            }
            if (capture) {
                Optional<TransformRejection> rewritten =
                        slotRewritten(plan, facts, targetArgs, landing, at);
                if (rewritten.isPresent()) {
                    sink.add(rewritten.get());
                    continue;
                }
            }
            // capturedLocals 读不出来时已把拒绝记进 sink；用 map 表达「读到才产出落点」，
            // 不再写一个 continue 形状的静默退出。
            java.util.Optional<PlannedSite> site = capturedLocals(plan, facts, handler, landing, classTable, sink)
                    .map(captured -> new PlannedSite(
                            new TransformSite(InjectionKind.INJECT, at.kind(), plan.targetClass(),
                                    plan.targetSelector(), at.target(), ordinal, window.selection()),
                            handler, landing, callbackInfo, capture, targetArgs, facts.isStatic(),
                            plan.cancellable(), shape.returnable(), shape.explicitReceiver(),
                            shape.receiverCast(), captured));
            site.ifPresent(planned::add);
        }
    }

    /**
     * 处理器形状的判定结果：要不要 ci、要不要捕获目标形参、接收者在哪儿、或者为什么拒。
     *
     * @param explicitReceiver 静态处理器把接收者写在第一个形参上（上游那套 {@code @Coerce} 形态）
     * @param receiverCast     要把 {@code this} 转成的声明类型；空表示按宿主类型直传
     */
    private record Shape(
            boolean callbackInfo, boolean capture, boolean returnable, boolean explicitReceiver,
            String receiverCast, Optional<TransformRejection> rejection) {}

    /**
     * 结构化判定处理器形状：返回值必须是 void、最后一个形参是 {@code CallbackInfo}（要的话）、
     * 其余形参与目标方法逐位相等。**不做描述符字符串拼接比较**——那种判据会在垫片换名、
     * 或同一类型被不同方式引用时悄悄失效，而失效的表现是"处理器形状不支持"，看起来像模组的错。
     */
    private static Shape shapeOf(
            InjectionPlan plan, HandlerMethod handler, InjectionPoint at, Map<String, byte[]> classTable) {
        Type returnType = Type.getReturnType(handler.descriptor());
        if (!returnType.equals(Type.VOID_TYPE)) {
            return reject(plan, "处理器 " + plan.handler() + " 的返回值是 " + returnType.getClassName()
                    + "；@Inject 处理器必须是 void");
        }
        if (plan.locals().prints()) {
            // PRINT 只打印局部变量表、根本不调处理器（CallbackInjector.java:456-460 在 checkDescriptor 之前就返回），
            // 所以这里不判签名，交给 capturedLocals 产出 PRINT_ONLY 并把表内容写进理由。
            return new Shape(true, false, false, false, null, Optional.empty());
        }
        if (plan.locals().captures()) {
            return captureShape(plan, handler, classTable);
        }
        Type[] declared = Type.getArgumentTypes(handler.descriptor());
        boolean returnable = declared.length > 0
                && CALLBACK_INFO_RETURNABLE_TYPE.equals(declared[declared.length - 1]);
        boolean callbackInfo = returnable
                || (declared.length > 0 && CALLBACK_INFO_TYPE.equals(declared[declared.length - 1]));
        if (!callbackInfo && declared.length > 0) {
            return reject(plan, "处理器 " + plan.handler() + " 的最后一个形参是 "
                    + declared[declared.length - 1].getClassName()
                    + "，不是 CallbackInfo/CallbackInfoReturnable；支持 ()V、CallbackInfo、"
                    + "CallbackInfoReturnable 与「目标形参… + 其中之一」几种");
        }
        if (returnable && Type.getReturnType(plan.targetDescriptor()).equals(Type.VOID_TYPE)) {
            return reject(plan, "处理器 " + plan.handler() + " 收 CallbackInfoReturnable，而目标方法 "
                    + plan.targetSelector() + " 返回 void：没有返回值可读可写，改收 CallbackInfo");
        }
        if (plan.cancellable() && !callbackInfo) {
            return reject(plan, "cancellable 的处理器 " + plan.handler()
                    + " 必须接收 CallbackInfo：短路要靠那个实例读状态");
        }
        Type[] targetArgs = Type.getArgumentTypes(plan.targetDescriptor());
        Type[] prefix = callbackInfo && declared.length > 1
                ? Arrays.copyOf(declared, declared.length - 1)
                : new Type[0];
        boolean explicitReceiver = false;
        String receiverCast = null;
        Type[] captured = prefix;
        if (handler.isStatic() && prefix.length == targetArgs.length + 1
                && prefix[0].getSort() == Type.OBJECT) {
            String declaredReceiver = prefix[0].getInternalName();
            String hostInternal = plan.targetClass().replace('.', '/');
            if (!hostInternal.equals(declaredReceiver)) {
                if (!handler.isCoerced(0)) {
                    return mismatch(plan, "处理器 " + plan.handler() + " 的第一个形参是 "
                            + prefix[0].getClassName() + "，既不是目标类 " + plan.targetClass()
                            + " 也不是宿主类，而且这个形参上没有 @Coerce；@Inject 的接收者形参只能是目标类，"
                            + "要用别的类型承载就必须标 @Coerce（上游同样拒）");
                }
                receiverCast = declaredReceiver;
            }
            explicitReceiver = true;
            captured = Arrays.copyOfRange(prefix, 1, prefix.length);
        }
        if (captured.length == 0) {
            return new Shape(callbackInfo, false, returnable, explicitReceiver, receiverCast, Optional.empty());
        }
        if (captured.length != targetArgs.length) {
            return mismatch(plan, "处理器 " + plan.handler() + " 捕获 " + captured.length + " 个目标形参，"
                    + "目标方法 " + plan.targetSelector() + " 有 " + targetArgs.length + " 个；"
                    + "上游 CallbackInjector 在形参个数不等时直接判签名不合法（形参只能是全列或只收 CallbackInfo）");
        }
        for (int i = 0; i < targetArgs.length; i++) {
            if (captured[i].equals(targetArgs[i])) {
                continue;
            }
            int handlerIndex = (explicitReceiver ? 1 : 0) + i;
            boolean coerced = handler.isCoerced(handlerIndex);
            FrameHierarchy.Assignability assignability = coerced
                    ? coercible(captured[i], targetArgs[i], classTable)
                    : FrameHierarchy.Assignability.NO;
            if (assignability == FrameHierarchy.Assignability.YES) {
                continue;
            }
            if (assignability == FrameHierarchy.Assignability.UNKNOWN) {
                return new Shape(false, false, false, false, null, Optional.of(refuse(plan,
                        TransformRejectionCode.FRAME_HIERARCHY_UNRESOLVED,
                        "处理器 " + plan.handler() + " 第 " + (handlerIndex + 1) + " 个形参 " + captured[i].getClassName()
                                + " 标了 @Coerce，而目标 " + targetArgs[i].getClassName()
                                + " 与它的层级关系在我们能读到的范围内解析不到（宿主类表与 classpath 都没有这条父链）；"
                                + "判不了能不能协变，就不写成「模组签名写错」——这是我们索引覆盖的缺口")));
            }
            return mismatch(plan, "处理器 " + plan.handler() + " 捕获的第 " + (i + 1) + " 个形参是 "
                    + captured[i].getClassName() + "，目标方法 " + plan.targetSelector()
                    + " 的对应形参是 " + targetArgs[i].getClassName()
                    + "；上游只允许两种放宽：这个形参标 @Coerce 且目标类型是它的子类型（数组逐维同维），"
                    + "或目标形参是 int 而处理器写的是 byte/short/char/boolean");
        }
        return new Shape(true, true, returnable, explicitReceiver, receiverCast, Optional.empty());
    }

    /**
     * 捕获局部变量时的处理器形状：{@code (目标形参…) + CallbackInfo + (帧里的前 N 个局部变量)}。
     *
     * <p>三处源码决定这个形状：捕获到的局部变量排在 CallbackInfo <b>之后</b>（{@code Target.java:546-566}
     * 把它们的描述符接在 {@code (形参…L<CallbackInfo>;} 后面）；目标形参必须全列捕获（{@code CallbackInjector.java:257-262}
     * 比对的 {@code descl} 由目标方法描述符原样拼出，少一个就长度不等）；CallbackInfo 在这里是必需的，
     * 因为局部变量要排在它后面才定位得到。
     *
     * <p>接收者形参那套（静态处理器把 {@code this} 写在第一个形参上）在捕获模式下不参与判定：
     * 帧从第一个非形参槽算起，前面已有的形参位全是形参或 ci，再挤一个接收者就没有可靠的位置了。
     */
    private static Shape captureShape(
            InjectionPlan plan, HandlerMethod handler, Map<String, byte[]> classTable) {
        Type returnType = Type.getReturnType(handler.descriptor());
        if (!returnType.equals(Type.VOID_TYPE)) {
            return reject(plan, "处理器 " + plan.handler() + " 的返回值是 " + returnType.getClassName()
                    + "；@Inject 处理器必须是 void");
        }
        Type[] declared = Type.getArgumentTypes(handler.descriptor());
        Type[] targetArgs = Type.getArgumentTypes(plan.targetDescriptor());
        if (declared.length <= targetArgs.length) {
            return reject(plan, "处理器 " + plan.handler() + " 只有 " + declared.length + " 个形参，而捕获模式下"
                    + "至少要有 " + targetArgs.length + " 个目标形参 + 1 个 CallbackInfo：目标方法 "
                    + plan.targetSelector() + " 的 " + targetArgs.length + " 个形参必须全列捕获，"
                    + "局部变量排在 CallbackInfo 之后");
        }
        Type callbackInfoArg = declared[targetArgs.length];
        boolean returnable = CALLBACK_INFO_RETURNABLE_TYPE.equals(callbackInfoArg);
        if (!returnable && !CALLBACK_INFO_TYPE.equals(callbackInfoArg)) {
            return reject(plan, "处理器 " + plan.handler() + " 的第 " + (targetArgs.length + 1) + " 个形参是 "
                    + callbackInfoArg.getClassName() + "，捕获模式下这里必须是 CallbackInfo/CallbackInfoReturnable："
                    + "捕获到的局部变量排在它后面");
        }
        if (returnable && Type.getReturnType(plan.targetDescriptor()).equals(Type.VOID_TYPE)) {
            return reject(plan, "处理器 " + plan.handler() + " 收 CallbackInfoReturnable，而目标方法 "
                    + plan.targetSelector() + " 返回 void：没有返回值可读可写，改收 CallbackInfo");
        }
        for (int i = 0; i < targetArgs.length; i++) {
            if (declared[i].equals(targetArgs[i])) {
                continue;
            }
            boolean coerced = handler.isCoerced(i);
            FrameHierarchy.Assignability assignability = coerced
                    ? coercible(declared[i], targetArgs[i], classTable)
                    : FrameHierarchy.Assignability.NO;
            if (assignability == FrameHierarchy.Assignability.YES) {
                continue;
            }
            return mismatch(plan, "处理器 " + plan.handler() + " 的第 " + (i + 1) + " 个形参是 "
                    + declared[i].getClassName() + "，目标方法 " + plan.targetSelector() + " 的对应形参是 "
                    + targetArgs[i].getClassName()
                    + "；捕获模式下目标形参必须全列且逐位相等（@Coerce 的两种放宽照旧）");
        }
        return new Shape(true, true, returnable, false, null, Optional.empty());
    }

    /**
     * 上游 {@code Injector.canCoerce} 的三种宽容，一一对应（{@code Injector.java:688-740}）：
     *
     * <ol>
     *   <li>数组：维数相同，元素类型逐个按下面的规则判；</li>
     *   <li>引用类型：{@code to.hasSuperClass(from, Traversal.ALL, true)}——<b>目标类型是处理器声明类型的子类型</b>，
     *       也就是处理器把形参写宽（收 {@code Object} 收 {@code String}）合法，写窄不合法；</li>
     *   <li>基本类型：{@code to == 'I' && "IBSCZ".indexOf(from) > -1}——目标形参是 {@code int}，
     *       而处理器写的是 {@code byte/short/char/boolean}。</li>
     * </ol>
     *
     * <p>三种都要求形参上有 {@code @Coerce}（上游 {@code checkCoerce} 里 {@code coerce == null} 直接抛），
     * 所以这条判据只在 {@code @Coerce} 存在时才被问到。**形参个数必须先相等**：个数不等时上游直接判不合法，
     * 按子集放宽会让我们生成少压参数的调用点，坏字节码落在我们手上。
     */
    private static FrameHierarchy.Assignability coercible(
            Type handlerType, Type targetType, Map<String, byte[]> classTable) {
        if (handlerType.equals(targetType)) {
            return FrameHierarchy.Assignability.YES;
        }
        int handlerSort = handlerType.getSort();
        int targetSort = targetType.getSort();
        // 只有**数组**走「逐维看元素类型」这一档。此前这里写的是 `handlerSort >= Type.ARRAY`，
        // 而 ASM 的排序里 OBJECT(10)/METHOD(11) 都大于 ARRAY(9)——于是两个普通引用类型也进了这一档，
        // `getElementType()` 拿一个对象类型去按数组解引用，ASM 直接抛
        // `IllegalArgumentException: Invalid descriptor: (L…;)V`。症状是「模组的合法描述符被判成非法」
        // （CoerceUnprovenHierarchyTest 三条、CoerceReceiverTest 的协变那条），而归因会指向模组签名写错。
        if (handlerSort == Type.ARRAY && targetSort == Type.ARRAY) {
            if (handlerType.getDimensions() != targetType.getDimensions()) {
                return FrameHierarchy.Assignability.NO;
            }
            return coercible(handlerType.getElementType(), targetType.getElementType(), classTable);
        }
        if (handlerSort == Type.OBJECT && targetSort == Type.OBJECT) {
            return new FrameHierarchy(classTable)
                    .assignability(targetType.getInternalName(), handlerType.getInternalName());
        }
        String declared = handlerType.getDescriptor();
        return "I".equals(targetType.getDescriptor()) && declared.length() == 1
                && "IBSCZ".indexOf(declared.charAt(0)) > -1
                ? FrameHierarchy.Assignability.YES
                : FrameHierarchy.Assignability.NO;
    }

    /**
     * 静态处理器的第一个形参是不是「接收者」：形参个数比目标方法多一个，且第一个是对象类型。
     *
     * <p>这条判据只用于在 {@code <init>} 的 HEAD 提前拦住「还没有 this 可传」的形态；接收者到底怎么压
     * 由 {@link #shapeOf} 判——两处都在，但只有 {@code shapeOf} 产出结论。
     */
    private static boolean declaresReceiverParameter(InjectionPlan plan, HandlerMethod handler) {
        if (!handler.isStatic()) {
            return false;
        }
        Type[] declared = handler.argumentTypes();
        if (declared.length == 0) {
            return false;
        }
        Type last = declared[declared.length - 1];
        if (!CALLBACK_INFO_TYPE.equals(last) && !CALLBACK_INFO_RETURNABLE_TYPE.equals(last)) {
            return false;
        }
        return declared.length - 1 == Type.getArgumentTypes(plan.targetDescriptor()).length + 1
                && declared[0].getSort() == Type.OBJECT;
    }

    private static Shape reject(InjectionPlan plan, String reason) {
        return new Shape(false, false, false, false, null, Optional.of(
                refuse(plan, TransformRejectionCode.INJECT_HANDLER_SHAPE_UNSUPPORTED, reason)));
    }

    private static Shape mismatch(InjectionPlan plan, String reason) {
        return new Shape(false, false, false, false, null, Optional.of(
                refuse(plan, TransformRejectionCode.INJECT_HANDLER_PARAMETERS_MISMATCH, reason)));
    }

    /** slice 求值失败的原因对应的拒绝码：三种原因不许并成一条，否则"不知道是哪一段"会被记成"匹配不到"。 */
    private static TransformRejectionCode codeOf(InstructionRange.Problem problem) {
        return switch (problem) {
            case REVERSED -> TransformRejectionCode.SLICE_REVERSED;
            case ENDPOINT_NOT_UNIQUE -> TransformRejectionCode.SLICE_ENDPOINT_NOT_UNIQUE;
            case ENDPOINT_UNMATCHED -> TransformRejectionCode.SLICE_ENDPOINT_UNMATCHED;
            case ENDPOINT_UNSUPPORTED -> TransformRejectionCode.MIXIN_SLICE_FORM_UNIMPLEMENTED;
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
        if (at.kind() == AtKind.CONSTANT) {
            // 落在常量指令上：判别式来自 @At("CONSTANT") 的 args（AtReader 已保证它存在）。
            List<HostScan.Instruction> matched = new ArrayList<>();
            at.constant().ifPresent(probe -> {
                for (HostScan.Instruction instruction : inWindow) {
                    if (instruction.constant().filter(probe::matches).isPresent()) {
                        matched.add(instruction);
                    }
                }
            });
            return matched;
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
        if (at.kind() == AtKind.INVOKE || at.kind() == AtKind.INVOKE_ASSIGN) {
            List<HostScan.Instruction> matched = new ArrayList<>();
            boolean returnsValue = at.kind() == AtKind.INVOKE_ASSIGN;
            at.target().flatMap(AtTarget::parse).ifPresent(target -> {
                String key = target.describe();
                for (HostScan.Instruction instruction : inWindow) {
                    if (!instruction.key().equals(key) || !matchesOpcode(at, instruction)) {
                        continue;
                    }
                    if (returnsValue && !hasReturnValue(instruction.key())) {
                        continue;
                    }
                    matched.add(instruction);
                }
            });
            return matched;
        }
        if (at.kind() == AtKind.JUMP) {
            // 上游 JumpInsnPoint（points/JumpInsnPoint.java:66-76）：只认跳转指令，opcode 未写则全部跳转。
            List<HostScan.Instruction> matched = new ArrayList<>();
            for (HostScan.Instruction instruction : inWindow) {
                if (isJump(instruction.opcode()) && matchesOpcode(at, instruction)) {
                    matched.add(instruction);
                }
            }
            return matched;
        }
        if (at.kind() == AtKind.INVOKE_STRING) {
            // 上游 BeforeStringInvoke（points/BeforeStringInvoke.java:122-160）：匹配的调用之前那条指令
            // 必须是压着同一个字符串的 LDC；判别式在 AtReader 里已保证存在。
            List<HostScan.Instruction> matched = new ArrayList<>();
            Optional<String> ldc = at.constant()
                    .flatMap(dev.unimute.inject.ConstantArgs::value)
                    .filter(value -> value instanceof String)
                    .map(value -> (String) value);
            if (ldc.isEmpty()) {
                return matched;
            }
            at.target().flatMap(AtTarget::parse).ifPresent(target -> {
                String key = target.describe();
                List<HostScan.Instruction> instructions = facts.instructions();
                for (HostScan.Instruction instruction : inWindow) {
                    if (!instruction.key().equals(key) || !matchesOpcode(at, instruction)) {
                        continue;
                    }
                    int previous = instruction.index() - 1;
                    if (previous < 0 || previous >= instructions.size()) {
                        continue;
                    }
                    boolean pushed = instructions.get(previous).constant()
                            .filter(value -> value.kind() == dev.unimute.inject.ConstantMatch.Kind.STRING)
                            .flatMap(dev.unimute.inject.ConstantValue::value)
                            .filter(value -> ldc.get().equals(value))
                            .isPresent();
                    if (pushed) {
                        matched.add(instruction);
                    }
                }
            });
            return matched;
        }
        Optional<String> memberKey = at.target().flatMap(literal -> memberKeyOf(at.kind(), literal));
        if (memberKey.isPresent()) {
            List<HostScan.Instruction> matched = new ArrayList<>();
            for (HostScan.Instruction instruction : inWindow) {
                if (instruction.key().equals(memberKey.get()) && matchesOpcode(at, instruction)) {
                    matched.add(instruction);
                }
            }
            return matched;
        }
        return List.of();
    }

    /**
     * 形参捕获的可用性判据：注入点之前如果有指令写进了某个形参的槽，那一格已经不是形参了。
     *
     * <p>为什么必须查而不是按固定偏移直接读：槽会被后续代码复用（{@code int x = ...} 常常就落在形参槽上），
     * 读出来的是别的值，而且栈帧完全合法——校验器不会报，玩家只会看到功能悄悄错。所以取不到就带码拒绝，
     * 理由写清"哪一格、槽号多少、被第几条指令覆盖"。
     */
    /**
     * 落点处的局部变量帧 + 处理器末段形参核对，产出要压进调用点的槽位清单。
     *
     * <p>语义按上游 {@code LocalCapture}：帧从第一个非形参槽起、按槽位升序、只取此刻在作用域的条目
     * （{@code CallbackInjector.java:709-723} 的 {@code Locals.loadLocals(localTypes, …, frameSize, extraArgs)}），
     * 处理器能收几个由它自己声明：{@code extraArgs = 形参个数 - 目标形参个数 - 1}
     * （{@code CallbackInjector.java:193-194}）。多收是签名不合法，<b>少收允许</b>——LVT 在不同环境下会变，
     * 这正是 {@code CAPTURE_FAILSOFT} 存在的理由。
     *
     * <p>四件事按顺序判，各有独立结局码，因为归因不同：
     *
     * <ol>
     *   <li>目标方法没有局部变量表 → <b>我们读不到调试信息</b>（生产 jar 常不带 {@code -g}），
     *       {@link TransformRejectionCode#INJECT_LOCALS_WITHOUT_LVT}；</li>
     *   <li>{@code PRINT} → 上游只打印不注入，{@link TransformRejectionCode#INJECT_LOCALS_PRINT_ONLY}，
     *       理由里带上表内容；</li>
     *   <li>帧为空 → {@link TransformRejectionCode#INJECT_LOCALS_EMPTY_FRAME}；</li>
     *   <li>处理器末段形参与帧的前 N 项不符 → {@link TransformRejectionCode#INJECT_LOCALS_SIGNATURE_UNMATCHED}，
     *       不做截断/加宽转型：那会让处理器对着一份被悄悄改过类型的值跑。</li>
     * </ol>
     *
     * <p>落点用<b>注入点自己的序号</b>（{@code landing}）而不是匹配到的指令序号：捕获说的是「注入发生的那一刻
     * 帧里有什么」。
     */
    private static Optional<java.util.List<CapturedLocal>> capturedLocals(
            InjectionPlan plan,
            HostScan.MethodFacts facts,
            HandlerMethod handler,
            int landing,
            Map<String, byte[]> classTable,
            List<TransformRejection> sink) {
        if (!plan.locals().captures() && !plan.locals().prints()) {
            return Optional.of(java.util.List.of());
        }
        if (!facts.hasLocalVariableTable()) {
            return captureFailure(plan, TransformRejectionCode.INJECT_LOCALS_WITHOUT_LVT,
                    "计划声明 locals=" + plan.locals() + "，而方法 " + plan.targetSelector()
                            + " 没有局部变量表：制品编译多半没带 -g，这是我们读不到调试信息，不是模组写错了",
                    sink);
        }
        Type[] args = Type.getArgumentTypes(plan.targetDescriptor());
        int frameSize = facts.isStatic() ? 0 : 1;
        for (Type arg : args) {
            frameSize += arg.getSize();
        }
        java.util.List<HostScan.LocalVar> frame = facts.localsFrom(frameSize, landing);
        if (plan.locals().prints()) {
            sink.add(refuse(plan, TransformRejectionCode.INJECT_LOCALS_PRINT_ONLY,
                    "locals=PRINT 是上游的开发期诊断模式：只把落点处的局部变量表打印出来、不注入回调"
                            + "（CallbackInjector.java:456-460）。落点第 " + landing + " 条处帧里的变量是 "
                            + frameText(frame) + "；这是我们的能力边界，不是模组写错，两边不要互相记债"));
            return Optional.empty();
        }
        if (frame.isEmpty()) {
            return captureFailure(plan, TransformRejectionCode.INJECT_LOCALS_EMPTY_FRAME,
                    "计划声明 locals=" + plan.locals() + "，而方法 " + plan.targetSelector() + " 的第 "
                            + frameSize + " 个槽之后、第 " + landing + " 条指令处没有任何在作用域内的局部变量",
                    sink);
        }
        Type[] declared = Type.getArgumentTypes(handler.descriptor());
        int tail = declared.length - args.length - 1;
        if (tail > frame.size()) {
            return captureFailure(plan, TransformRejectionCode.INJECT_LOCALS_SIGNATURE_UNMATCHED,
                    "处理器 " + plan.handler() + " 在 CallbackInfo 之后还要 " + tail + " 个局部变量，而落点第 "
                            + landing + " 条处帧里只有 " + frame.size() + " 个：" + frameText(frame),
                    sink);
        }
        java.util.List<CapturedLocal> captured = new ArrayList<>();
        for (int i = 0; i < tail; i++) {
            HostScan.LocalVar local = frame.get(i);
            Type declaredType = declared[args.length + 1 + i];
            int handlerIndex = args.length + 1 + i;
            if (declaredType.getDescriptor().equals(local.descriptor())) {
                captured.add(new CapturedLocal(local.slot(), local.descriptor()));
                continue;
            }
            FrameHierarchy.Assignability assignability = handler.isCoerced(handlerIndex)
                    ? coercible(declaredType, Type.getType(local.descriptor()), classTable)
                    : FrameHierarchy.Assignability.NO;
            if (assignability == FrameHierarchy.Assignability.UNKNOWN) {
                sink.add(refuse(plan, TransformRejectionCode.FRAME_HIERARCHY_UNRESOLVED,
                        "处理器 " + plan.handler() + " 第 " + (handlerIndex + 1) + " 个形参 "
                                + declaredType.getClassName() + " 标了 @Coerce，而落点处那个局部变量是 "
                                + Type.getType(local.descriptor()).getClassName()
                                + "，两者层级关系在我们能读到的范围内解析不到：判不了就不写成「模组签名写错」"));
                return Optional.empty();
            }
            if (assignability == FrameHierarchy.Assignability.YES) {
                captured.add(new CapturedLocal(local.slot(), local.descriptor()));
                continue;
            }
            sink.add(refuse(plan, TransformRejectionCode.INJECT_LOCALS_SIGNATURE_UNMATCHED,
                    "处理器 " + plan.handler() + " 第 " + (handlerIndex + 1) + " 个形参是 "
                            + declaredType.getClassName() + "，而落点第 " + landing + " 条处帧里的第 " + (i + 1)
                            + " 个变量（\"" + local.name() + "\"、槽 " + local.slot() + "）是 "
                            + Type.getType(local.descriptor()).getClassName()
                            + "；不做截断/加宽转型，否则处理器会对着被悄悄改过类型的值跑"));
            return Optional.empty();
        }
        return Optional.of(java.util.List.copyOf(captured));
    }

    /** 帧的可读形态「名字:槽:描述符」，拒绝理由里用来告诉作者我们看到了什么。 */
    private static String frameText(java.util.List<HostScan.LocalVar> frame) {
        StringBuilder joined = new StringBuilder("[");
        for (HostScan.LocalVar local : frame) {
            if (joined.length() > 1) {
                joined.append(", ");
            }
            joined.append(local.name()).append(':').append(local.slot()).append(':').append(local.descriptor());
        }
        return joined.append(']').toString();
    }

    /**
     * {@code @At("INVOKE_ASSIGN")} 的落点：那次调用<b>之后</b>，紧跟的 store 再往后一条。
     *
     * <p>上游 {@code AfterInvoke.addInsn}（{@code points/AfterInvoke.java:47-60}）先丢掉返回 void 的调用，
     * 取 {@code nextNode}，若那条是 {@code opcode >= ISTORE} 的局部变量指令再 {@code nextNode} 一次——
     * 所以落点在赋值完成之后，栈上是干净的。不照搬这一步的后果是：回调插在返回值还压在栈上的位置，
     * 生成代码本身合法（值是压在回调压的那些值下面），但回调一短路就留下一个没人收的值。
     *
     * @return 落点指令序号；调用之后没有指令（畸形字节码）时返回 -1，由调用方按越界拒绝
     */
    private static int assignmentLanding(HostScan.MethodFacts facts, int callIndex) {
        int landing = callIndex + 1;
        if (landing >= facts.instructionCount()) {
            return -1;
        }
        HostScan.Instruction next = facts.instructions().get(landing);
        boolean store = next.opcode() >= org.objectweb.asm.Opcodes.ISTORE
                && next.opcode() <= org.objectweb.asm.Opcodes.ASTORE;
        return store ? landing + 1 : landing;
    }

    /** 跳转指令（{@code JumpInsnNode} 那一族，不含 switch）。 */
    private static boolean isJump(int opcode) {
        return (opcode >= org.objectweb.asm.Opcodes.IFEQ && opcode <= org.objectweb.asm.Opcodes.JSR)
                || opcode == org.objectweb.asm.Opcodes.IFNULL
                || opcode == org.objectweb.asm.Opcodes.IFNONNULL;
    }

    /** 调用键 {@code L<owner>;<name>(…)T} 是否返回非 void：{@code INVOKE_ASSIGN} 只认有返回值的调用。 */
    private static boolean hasReturnValue(String key) {
        int paren = key.lastIndexOf(')');
        if (paren < 0 || paren + 1 >= key.length()) {
            return false;
        }
        return key.charAt(paren + 1) != 'V';
    }

    private static Optional<TransformRejection> slotRewritten(
            InjectionPlan plan,
            HostScan.MethodFacts facts,
            Type[] targetArgs,
            int landing,
            InjectionPoint at) {
        int slot = facts.isStatic() ? 0 : 1;
        for (int position = 0; position < targetArgs.length; position++) {
            Type arg = targetArgs[position];
            for (HostScan.Instruction instruction : facts.instructions()) {
                if (instruction.index() >= landing) {
                    break;
                }
                if (!instruction.writesSlot(slot)) {
                    continue;
                }
                return Optional.of(refuse(plan, TransformRejectionCode.INJECT_CAPTURE_SLOT_REWRITTEN,
                        "第 " + (position + 1) + " 个形参（" + arg.getClassName() + "）的槽 " + slot
                                + " 在第 " + instruction.index() + " 条指令（opcode=" + instruction.opcode()
                                + "）就被覆盖了，而注入点 " + at.describe() + " 落在第 " + landing
                                + " 条之后：那一格此刻不是形参，读完是错值"));
            }
            slot += arg.getSize();
        }
        return Optional.empty();
    }

    /**
     * {@code @At(FIELD)} 与 {@code @At(NEW)} 的匹配键：字段是 {@code Lowner;name:desc}，构造点是 {@code Lowner;}。
     *
     * <p>两种字面量都允许点分或内部名写法的 owner（制品里两种都见过）；形态不对给空，由调用方记"匹配不到"，
     * 不猜一个最接近的键——猜出来的键在别的制品上会静默命中别的成员。
     */
    private static Optional<String> memberKeyOf(AtKind kind, String literal) {
        String text = literal.trim();
        if (kind == AtKind.FIELD) {
            // 字段字面量是 Lowner;name:desc —— 以描述符结尾，不以 ';' 结尾。
            int colon = text.indexOf(':');
            int semicolon = text.indexOf(';');
            if (!text.startsWith("L") || colon < 0 || semicolon < 0 || semicolon > colon) {
                return Optional.empty();
            }
            return Optional.of(text.replace('.', '/'));
        }
        if (kind == AtKind.NEW) {
            if (text.startsWith("L") && text.endsWith(";")) {
                return Optional.of(text.replace('.', '/'));
            }
            if (text.startsWith("L")) {
                return Optional.of(text.replace('.', '/') + ";");
            }
            return Optional.of("L" + text.replace('.', '/') + ";");
        }
        return Optional.empty();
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
        if (wanted == -1) {
            // 上游 At.java:174-185：-1 不改变行为、返回全部匹配。显式写 -1 与不写必须等价（矩阵 B02）。
            return candidates;
        }
        if (wanted < -1) {
            // 上游 InjectionPointData.java:122 `this.ordinal = Math.max(-1, ordinal);`：
            // 任何小于 -1 的值一律夹成 -1（= 全部匹配），上游从不因此报错。
            // 此前我们按「既不是 -1 也不是序号」拒，是把上游的宽容翻成了我们的错误码。
            return candidates;
        }
        if (wanted >= candidates.size()) {
            // 「这一轮没找到这个目标」，交给 require/expect 的计数规则；绝不挪到相邻指令上。
            sink.add(refuse(plan, TransformRejectionCode.AT_TARGET_ABSENT_IN_METHOD,
                    at.kind() + " 注入点在区间内只有 " + candidates.size() + " 处命中，ordinal=" + wanted
                            + " 这一轮没有目标"));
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
            if (at.isPresent() && (at.get().kind() == AtKind.FIELD || at.get().kind() == AtKind.NEW)) {
                at.get().target().flatMap(literal -> memberKeyOf(at.get().kind(), literal))
                        .ifPresent(targets::add);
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
                "class 字节码无法解析: " + Failures.messageOf(malformed))));
    }

    /** 值通道（`frameFailure()`）与异常通道共用一处拒绝构造：两条路给出的码必须相同。 */

    private static TransformResult refuseUnresolvedHierarchy(List<PlannedSite> planned, String reason) {
        List<TransformRejection> rejections = new ArrayList<>();
        for (PlannedSite site : planned) {
            rejections.add(new TransformRejection(TransformRejectionCode.FRAME_HIERARCHY_UNRESOLVED,
                    site.site().targetClass(), site.site().member(), "<handler>",
                    "这条注入要重算栈帧（要传 CallbackInfo 或按取消状态短路），但类型解析失败：" + reason
                            + "；不猜父类，宁可拒绝"));
        }
        return new TransformResult.Rejected(rejections);
    }

    /**
     * 捕获失败按 {@code locals} 的三档分派结局（上游 {@code CallbackInjector.java:470-500}）。
     *
     * <p>折成一个布尔曾是这里的错：{@code CAPTURE_FAILSOFT} 的模组按上游写法声明「签名对不上就跳过」，
     * 我们却一律拒绝整条注入，把写对的模组判死。三档现在各有各的去处：
     *
     * <ul>
     *   <li>{@code CAPTURE_FAILSOFT} → 仍然记一条台账行（跳过不是静默），但状态是 SKIPPED，
     *       不把整件制品判成 REFUSED；</li>
     *   <li>{@code CAPTURE_FAILHARD} → 拒绝，带上具体原因码（缺 LVT / 空帧 / 形参不符）；</li>
     *   <li>{@code CAPTURE_FAILEXCEPTION} → 拒绝，用专属码 {@code INJECT_LOCALS_FAIL_EXCEPTION}：
     *       上游在这一档生成必抛桩，我们把失败提到变换期并点名。</li>
     * </ul>
     *
     * <p>三种模式在台账上因此是三种可分辨的结局（状态或码不同），不是一个布尔的两个分支。
     */
    private static Optional<java.util.List<CapturedLocal>> captureFailure(
            InjectionPlan plan,
            TransformRejectionCode cause,
            String reason,
            List<TransformRejection> sink) {
        String note =
                switch (plan.locals()) {
                    case CAPTURE_FAILSOFT -> "；CAPTURE_FAILSOFT 的语义是「打印警告并跳过该注入点」"
                            + "（CallbackInjector.java:470-500）：本条按跳过记账，不拒绝整件制品";
                    case CAPTURE_FAILEXCEPTION -> "；CAPTURE_FAILEXCEPTION 的语义是「生成必抛 InjectionError 的桩」，"
                            + "把失败推迟到调用那一刻；我们在变换期就停下，免得它变成运行期崩溃";
                    default -> "；CAPTURE_FAILHARD：上游硬失败，这里同样拒绝";
                };
        TransformRejectionCode code = plan.locals() == LocalsCapture.CAPTURE_FAILEXCEPTION
                ? TransformRejectionCode.INJECT_LOCALS_FAIL_EXCEPTION
                : cause;
        sink.add(refuse(plan, code, reason + note));
        return Optional.empty();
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
    /**
     * 一条要压栈的局部变量捕获。
     *
     * @param slot       槽号（LVT 给的，不是我们推的）
     * @param descriptor 类型描述符，决定用 ILOAD/LLOAD/ALOAD 哪条
     */
    private record CapturedLocal(int slot, String descriptor) {}

    private record PlannedSite(
            TransformSite site,
            HandlerMethod handler,
            int instructionIndex,
            boolean callbackInfo,
            boolean capture,
            Type[] targetArgs,
            boolean targetIsStatic,
            boolean cancellable,
            boolean returnable,
            boolean explicitReceiver,
            String receiverCast,
            java.util.List<CapturedLocal> capturedLocals) {

        /** 这条落点要不要先压一个 {@code this}：实例处理器要，静态处理器把接收者写成形参时也要。 */
        private boolean needsReceiver() {
            return handler.needsReceiver() || explicitReceiver;
        }
    }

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
            return new InjectingMethodVisitor(plain, planned, locals.getOrDefault(name + descriptor, 0), descriptor);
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
        /** 原返回值暂存槽：紧跟在 ciSlot 之后，不与任何原局部变量争位。 */
        private final int valueSlot;
        private int index;
        /** 当前正在访问的指令操作码；非指令访问时为 -1。 */
        private int currentOpcode = -1;

        /** 被注入方法自己的返回类型：**从方法描述符取**，不从当前指令猜。 */
        private final Type returnType;

        private InjectingMethodVisitor(
                MethodVisitor delegate, List<PlannedSite> planned, int firstFreeSlot, String descriptor) {
            super(Opcodes.ASM9, delegate);
            this.ciSlot = firstFreeSlot;
            this.valueSlot = firstFreeSlot + 1;
            this.returnType = Type.getReturnType(descriptor);
            boolean needsReceiver = false;
            for (PlannedSite site : planned) {
                byIndex.computeIfAbsent(site.instructionIndex(), unused -> new ArrayList<>()).add(site);
                needsReceiver |= site.needsReceiver();
            }
            this.receiverSlot = needsReceiver;
        }

        @Override
        public void visitMaxs(int maxStack, int maxLocals) {
            // +2：原返回值暂存槽在 long/double 时占两格；+1：实例处理器要压的 receiver。
            super.visitMaxs(receiverSlot ? maxStack + 1 : maxStack, maxLocals + 2);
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
            String ciClass = site.returnable() ? CALLBACK_INFO_RETURNABLE : CALLBACK_INFO;
            // 落在 xRETURN 之前、且方法有返回值时，原返回值此刻就在操作数栈顶。**先把它下栈**：
            // 不存就造不了回调（NEW/DUP 会把它压在下面），而造出来的 CallbackInfoReturnable 读到的
            // 只能是 null/0——这就是第五轮 PackMount.reorder 拿到 null 的直接原因。
            Type returned = site.returnable() ? returnType : Type.VOID_TYPE;
            // 「值在栈上」由**落点种类**决定，不由当前指令猜：{@code @At("RETURN")} 的落点就在 xRETURN 之前，
            // 此刻栈顶就是返回值；{@code TAIL} 只有真的落在 xRETURN 前才带值。
            boolean carriesValue = site.returnable() && returned.getSort() != Type.VOID
                    && takesValueFromStack(site);
            if (carriesValue) {
                mv.visitVarInsn(storeOpcode(returned), valueSlot);
            }
            mv.visitTypeInsn(Opcodes.NEW, ciClass);
            mv.visitInsn(Opcodes.DUP);
            mv.visitLdcInsn(site.site().member());
            mv.visitInsn(site.cancellable() ? Opcodes.ICONST_1 : Opcodes.ICONST_0);
            if (carriesValue) {
                // 按真实返回类型选三参构造：原语各有自己的重载，不许一律走 Object（会装箱，且 (Z) 的
                // 语义会从「原值」变成「装箱后的 true/false」）。
                mv.visitVarInsn(loadOpcode(returned), valueSlot);
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, ciClass, "<init>", callbackConstructor(returned), false);
            } else {
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, ciClass, "<init>", "(Ljava/lang/String;Z)V", false);
            }
            mv.visitVarInsn(Opcodes.ASTORE, ciSlot);
            if (site.needsReceiver()) {
                mv.visitVarInsn(Opcodes.ALOAD, 0);
                if (site.receiverCast() != null) {
                    mv.visitTypeInsn(Opcodes.CHECKCAST, site.receiverCast());
                }
            }
            if (site.capture()) {
                loadTargetArguments(site.targetArgs(), site.targetIsStatic());
            }
            mv.visitVarInsn(Opcodes.ALOAD, ciSlot);
            // 捕获的局部变量排在 CallbackInfo 之后：上游 CallbackInjector.java:709-723 的压栈顺序是
            // this → 形参 → ci → 局部变量，Target.java:546-566 的回调描述符也是这个次序。
            for (CapturedLocal local : site.capturedLocals()) {
                mv.visitVarInsn(loadOpcode(local.descriptor()), local.slot());
            }
            if (handler.isStatic()) {
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, handler.owner(), handler.name(),
                        handler.descriptor(), handler.ownerIsInterface());
            } else {
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, handler.owner(), handler.name(),
                        handler.descriptor(), false);
            }
            if (site.cancellable()) {
                Label continueLabel = new Label();
                mv.visitVarInsn(Opcodes.ALOAD, ciSlot);
                mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, CALLBACK_INFO, "isCancelled", "()Z", false);
                mv.visitJumpInsn(Opcodes.IFEQ, continueLabel);
                emitReturnFromCallbackInfo(site, ciClass);
                mv.visitLabel(continueLabel);
            }
            if (carriesValue) {
                // 原来那条 xRETURN 还要一个值。**从 ci 取**而不是把暂存值放回去：setReturnValue 之后
                // 「方法返回被替换的值」正是上游语义，读暂存槽等于让替换静默失效。
                pushReturnValue(ciClass, returned);
            }
        }

        /** 这条落点在执行到它那一刻，栈顶是不是返回值：{@code RETURN} 恒是，{@code TAIL} 只在真落在 xRETURN 前时是。 */
        private boolean takesValueFromStack(PlannedSite site) {
            return site.site().atKind() == AtKind.RETURN
                    || (site.site().atKind() == AtKind.TAIL && isValueReturnOpcode(currentOpcode));
        }

        /** 只有带值的 xRETURN 才需要先下栈；void 的 RETURN 与其它指令都不需要。 */
        private static boolean isValueReturnOpcode(int opcode) {
            return opcode >= Opcodes.IRETURN && opcode < Opcodes.RETURN;
        }

        private static int storeOpcode(Type type) {
            return switch (type.getSort()) {
                case Type.LONG -> Opcodes.LSTORE;
                case Type.FLOAT -> Opcodes.FSTORE;
                case Type.DOUBLE -> Opcodes.DSTORE;
                case Type.OBJECT, Type.ARRAY -> Opcodes.ASTORE;
                default -> Opcodes.ISTORE;
            };
        }

        private static int loadOpcode(Type type) {
            return switch (type.getSort()) {
                case Type.LONG -> Opcodes.LLOAD;
                case Type.FLOAT -> Opcodes.FLOAD;
                case Type.DOUBLE -> Opcodes.DLOAD;
                case Type.OBJECT, Type.ARRAY -> Opcodes.ALOAD;
                default -> Opcodes.ILOAD;
            };
        }

        /** 三参构造的描述符：原语用各自的描述符，对象/数组统一走 {@code Object} 重载。 */
        private static String callbackConstructor(Type type) {
            String value = switch (type.getSort()) {
                case Type.OBJECT, Type.ARRAY -> "Ljava/lang/Object;";
                default -> type.getDescriptor();
            };
            return "(Ljava/lang/String;Z" + value + ")V";
        }

        /** 按描述符选装载指令：捕获变量的类型决定了压栈用哪条，猜错会生成栈形状不对的字节码。 */
        private static int loadOpcode(String descriptor) {
            return switch (descriptor.charAt(0)) {
                case 'J' -> Opcodes.LLOAD;
                case 'F' -> Opcodes.FLOAD;
                case 'D' -> Opcodes.DLOAD;
                case 'L', '[' -> Opcodes.ALOAD;
                default -> Opcodes.ILOAD;
            };
        }

        /**
         * 短路返回：目标方法要么 void，要么按它自己的返回类型返回 {@code CallbackInfoReturnable} 里的值。
         *
         * <p>逐格按描述符取，不走 {@code Object} 通道：原语读 shim 上对应的
         * {@code getReturnValueZ/B/C/S/I/J/F/D}，对象读 {@code getReturnValue()} 再 {@code CHECKCAST} 到目标类型。
         * 从 {@code Object} 通道拆箱会让 {@code (Z)} 这类原语的零值语义出错，还会多一次装箱。
         */
        private void emitReturnFromCallbackInfo(PlannedSite site, String ciClass) {
            if (returnType.getSort() == Type.VOID) {
                mv.visitInsn(Opcodes.RETURN);
                return;
            }
            pushReturnValue(ciClass, returnType);
            mv.visitInsn(returnType.getOpcode(Opcodes.IRETURN));
        }

        /**
         * 按目标方法的真实返回类型把 {@code ci} 里的返回值压上栈。
         *
         * <p>逐格按描述符取：原语读 shim 上对应的 {@code getReturnValueZ/B/C/S/I/J/F/D}，对象读
         * {@code getReturnValue()} 再 {@code CHECKCAST}。走 {@code Object} 通道会让原语多一次装箱，
         * 且 {@code (Z)} 的零值/真值语义会跟着变。
         */
        private void pushReturnValue(String ciClass, Type returnType) {
            mv.visitVarInsn(Opcodes.ALOAD, ciSlot);
            switch (returnType.getSort()) {
                case Type.BOOLEAN -> mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, ciClass, "getReturnValueZ", "()Z", false);
                case Type.BYTE -> mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, ciClass, "getReturnValueB", "()B", false);
                case Type.CHAR -> mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, ciClass, "getReturnValueC", "()C", false);
                case Type.SHORT -> mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, ciClass, "getReturnValueS", "()S", false);
                case Type.INT -> mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, ciClass, "getReturnValueI", "()I", false);
                case Type.LONG -> mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, ciClass, "getReturnValueJ", "()J", false);
                case Type.FLOAT -> mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, ciClass, "getReturnValueF", "()F", false);
                case Type.DOUBLE -> mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, ciClass, "getReturnValueD", "()D", false);
                default -> {
                    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, ciClass, "getReturnValue",
                            "()Ljava/lang/Object;", false);
                    mv.visitTypeInsn(Opcodes.CHECKCAST, returnType.getSort() == Type.ARRAY
                            ? returnType.getDescriptor()
                            : returnType.getInternalName());
                }
            }
        }

        @Override
        public void visitInsn(int opcode) {
            currentOpcode = opcode;
            before();
            currentOpcode = -1;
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
