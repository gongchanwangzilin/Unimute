package dev.unimute.inject.redirect;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.InjectionKind;
import dev.unimute.inject.InjectionPlan;
import dev.unimute.inject.InjectionPoint;
import dev.unimute.inject.injectAt.AtTarget;
import dev.unimute.inject.injectAt.FrameHierarchy;
import dev.unimute.inject.injectAt.HandlerLookup;
import dev.unimute.inject.injectAt.HandlerMethod;
import dev.unimute.inject.injectAt.HostScan;
import dev.unimute.inject.injectAt.InstructionRange;
import dev.unimute.inject.injectAt.StackSpill;
import dev.unimute.inject.injectAt.TransformRejection;
import dev.unimute.inject.injectAt.TransformRejectionCode;
import dev.unimute.inject.injectAt.TransformResult;
import dev.unimute.inject.injectAt.TransformSite;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * {@code @Redirect} 的字节码落地：把匹配 {@code at.target} 的调用指令换成处理器调用。
 *
 * <p>v1 只处理 {@code at = INVOKE}——也就是"换掉某一个方法调用"。改写是把原来的
 * {@code INVOKEVIRTUAL/INVOKESTATIC/INVOKEINTERFACE/INVOKESPECIAL} 原地换成一条 {@code INVOKESTATIC}，
 * 因此栈上形状必须一模一样：
 *
 * <ul>
 *   <li>被替换的是静态调用时，处理器描述符与被替换方法的描述符相等；</li>
 *   <li>被替换的是实例调用时，接收者已经在栈上，处理器描述符是
 *       {@code (L<owner>;<args>)<ret>}——接收者成为第一个参数。</li>
 * </ul>
 *
 * <p>描述符不等价一律按 {@link TransformRejectionCode#REDIRECT_HANDLER_DESCRIPTOR_MISMATCH} 拒绝，并把
 * 期望与实际两个描述符都写进理由：就地替换会改变栈形状，栈帧表随之失效，那不是"略有偏差"而是坏字节码。
 *
 * <p>{@code at.target} 的 owner 不按包名过滤：渲染组里最常见的目标
 * {@code Lcom/mojang/blaze3d/systems/RenderSystem;isOnRenderThread()Z}（非 MC 包、无参、返回
 * {@code boolean}）与 Minecraft 自己包里的目标走同一套核对，没有隐藏的白名单。
 *
 * <p>实例处理器（已被 {@code MixinMerge} 合入宿主）同样可以承载：它的 {@code this} 必须压在现有实参
 * <b>之下</b>，所以就地替换前先把栈上那些值整体搬进目标方法末尾的临时槽，压 {@code ALOAD 0}，再按原顺序
 * 压回（{@link dev.unimute.inject.injectAt.StackSpill}）。搬运用的是直线代码，跳转目标处的栈形状不变，
 * 因此原栈帧表仍然成立；{@code long}/{@code double} 按两槽分配，不会踩到相邻槽。
 *
 * <p>处理器的形参可以在被替换指令要求的那几位之后再接若干位，上游约定是「<b>按顺序逐个接收目标方法的形参</b>」
 * （不是 {@code @Local}：那个是 MixinExtras 的语法糖，不在 Mixin 自己的捕获语义里）。例如 sodium 的
 * {@code BackgroundRendererMixin.redirectSampleColor} 在 {@code (Vector3d, RgbFetcher)} 之后接了
 * {@code (Camera, float, ClientWorld, int, float)}，正好等于被注入方法 {@code render} 的五个形参。
 * 这几位从目标方法的形参槽里读，所以与栈上已压好的操作数无关，也不会被 {@link StackSpill} 的临时槽覆盖。
 * 数量超出目标形参、类型不符、需要 {@code @Coerce} 转换的一律记
 * {@link TransformRejectionCode#REDIRECT_HANDLER_CAPTURE_MISMATCH}。
 *
 * <p>{@code FIELD}、{@code NEW} 注入点与构造器 {@code <init>} 的替换都不在能力内，各有独立拒绝码；
 * 一条计划落不下去，整类不产出字节码。
 */
public final class RedirectTransform {

    private RedirectTransform() {}

    /**
     * 把 {@code @Redirect} 计划写进宿主类字节码。
     *
     * @param hostBytes 宿主类字节码
     * @param plans     注入计划；只有 {@code REDIRECT} 计划由本变换器承担
     * @param handlers  处理器表，用来核对处理器存在、static、对宿主可见且描述符等价
     */
    public static TransformResult apply(byte[] hostBytes, List<InjectionPlan> plans, HandlerLookup handlers) {
        return apply(hostBytes, plans, handlers, Map.of());
    }

    /**
     * 带宿主类表的写法。
     *
     * <p>此前这里写死 {@code COMPUTE_MAXS}：它只算 maxStack/maxLocals，**不重算 StackMapTable**。
     * 重定向把一次调用换成处理器调用、并在两侧压弹栈，原帧于是与实际栈形对不上——我们交出去的
     * 字节码在游戏的类校验器里才崩，报错完全不指向我们。与 {@code InjectTransform}/{@code ArgTransform}
     * 同源：{@link FrameHierarchy} 出 writer，读的时候展开帧。
     */
    public static TransformResult apply(
            byte[] hostBytes, List<InjectionPlan> plans, HandlerLookup handlers, Map<String, byte[]> classTable) {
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
        Map<String, Integer> locals = HostScan.maxLocals(reader);
        List<TransformRejection> rejections = new ArrayList<>();
        List<PlannedSite> planned = new ArrayList<>();
        for (InjectionPlan plan : plans) {
            resolvePlan(scan, plan, handlers, locals, planned, rejections);
        }
        if (!rejections.isEmpty()) {
            return new TransformResult.Rejected(rejections);
        }
        Map<String, List<PlannedSite>> byMember = new TreeMap<>();
        for (PlannedSite site : planned) {
            byMember.computeIfAbsent(site.site().member(), unused -> new ArrayList<>()).add(site);
        }
        FrameHierarchy hierarchy = new FrameHierarchy(classTable);
        ClassWriter writer = hierarchy.writer();
        reader.accept(new RedirectingClassVisitor(writer, byMember), ClassReader.EXPAND_FRAMES);
        // 算不出层级是返回值不是异常：那种情况下这一份字节码必须丢掉。
        String frameFailure = hierarchy.frameFailure().orElse("");
        if (!frameFailure.isEmpty()) {
            return new TransformResult.Rejected(List.of(new TransformRejection(
                    TransformRejectionCode.FRAME_HIERARCHY_UNRESOLVED, plans.get(0).targetClass(),
                    plans.get(0).targetSelector(), plans.get(0).handler(), frameFailure)));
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
            Map<String, Integer> locals,
            List<PlannedSite> planned,
            List<TransformRejection> sink) {
        if (plan.kind() != InjectionKind.REDIRECT) {
            sink.add(refuse(plan, TransformRejectionCode.KIND_UNSUPPORTED,
                    "@Redirect 变换只承担 REDIRECT 计划，收到 " + plan.kind() + "；@Inject 计划交给 InjectTransform"));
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
                    "@Redirect 计划没有注入点；没有 target 就无从确定替换对象"));
            return;
        }
        if (at.get().kind() != AtKind.INVOKE && at.get().kind() != AtKind.FIELD) {
            sink.add(refuse(plan, TransformRejectionCode.REDIRECT_AT_KIND_UNSUPPORTED,
                    "v1 的 @Redirect 变换只换方法调用（INVOKE）与字段读写（FIELD），收到 " + at.get().kind()
                            + "；对象构造需要另一套指令改写路径"));
            return;
        }
        Optional<String> literal = at.get().target();
        if (literal.isEmpty()) {
            sink.add(refuse(plan, TransformRejectionCode.AT_TARGET_MISSING,
                    at.get().kind() + " 重定向没有 target，无法确定要替换哪个成员"));
            return;
        }
        if (at.get().kind() == AtKind.FIELD) {
            Optional<FieldTarget> field = FieldTarget.parse(literal.get());
            if (field.isEmpty()) {
                sink.add(refuse(plan, TransformRejectionCode.AT_TARGET_MALFORMED,
                        "at.target=\"" + literal.get() + "\" 不是 L<owner>;<name>:<descriptor> 形态"));
                return;
            }
            Optional<HandlerMethod> readHandler =
                    HandlerLookup.resolve(handlers, plan, scan.className(), true, sink);
            if (readHandler.isPresent()) {
                replaceField(plan, at.get(), facts.get(), field.get(), readHandler.get(), locals, planned, sink);
            }
            return;
        }
        Optional<AtTarget> parsed = AtTarget.parse(literal.get());
        if (parsed.isEmpty()) {
            sink.add(refuse(plan, TransformRejectionCode.AT_TARGET_MALFORMED,
                    "at.target=\"" + literal.get() + "\" 不是 L<owner>;<name><descriptor> 形态"));
            return;
        }
        AtTarget callTarget = parsed.get();
        if ("<init>".equals(callTarget.name()) || "<clinit>".equals(callTarget.name())) {
            sink.add(refuse(plan, TransformRejectionCode.REDIRECT_INIT_UNSUPPORTED,
                    "v1 不替换构造器 " + callTarget.describe()
                            + "：未初始化对象要工厂式改写，不是一条 INVOKESTATIC 能替代的"));
            return;
        }
        Optional<HandlerMethod> handler = HandlerLookup.resolve(handlers, plan, scan.className(), true, sink);
        if (handler.isPresent()) {
            replace(plan, at.get(), facts.get(), callTarget, handler.get(), locals, planned, sink);
        }
    }

    private static void replace(
            InjectionPlan plan,
            InjectionPoint at,
            HostScan.MethodFacts facts,
            AtTarget callTarget,
            HandlerMethod handler,
            Map<String, Integer> locals,
            List<PlannedSite> planned,
            List<TransformRejection> sink) {
        Optional<InstructionRange.Range> window = window(plan, facts, sink);
        List<HostScan.Instruction> sites = new ArrayList<>();
        for (HostScan.Instruction instruction : facts.instructions()) {
            if (window.isPresent() && instruction.key().equals(callTarget.describe())
                    && within(window.get(), instruction)) {
                sites.add(instruction);
            }
        }
        if (sites.isEmpty()) {
            sink.add(refuse(plan, TransformRejectionCode.AT_TARGET_ABSENT_IN_METHOD,
                    "方法 " + plan.targetSelector() + " 里没有对 " + callTarget.describe() + " 的调用"));
            return;
        }
        if (!countsAgree(plan, sites.size(), "INVOKE " + callTarget.describe(), sink)) {
            return;
        }
        List<Integer> selected = selectMatches(
                sites.size(), at.ordinal(), plan, "INVOKE " + callTarget.describe(), sink);
        for (int index : selected) {
            HostScan.Instruction instruction = sites.get(index);
            int opcode = instruction.opcode();
            String expected = expectedDescriptor(opcode, callTarget);
            CaptureSlots captured = resolveCaptures(plan, expected, handler, facts);
            if (captured.rejection().isPresent()) {
                sink.add(captured.rejection().get());
                continue;
            }
            if (!baseArgsMatch(expected, handler.descriptor())) {
                sink.add(refuse(plan, TransformRejectionCode.REDIRECT_HANDLER_DESCRIPTOR_MISMATCH,
                        "替换 " + callTarget.describe() + "（" + opcodeName(opcode) + "）要求处理器描述符 "
                                + expected + "，处理器 " + plan.handler() + " 却是 " + handler.descriptor()));
                continue;
            }
            ReturnShape returnShape = returnShape(handler, expected);
            if (returnShape.refused()) {
                sink.add(refuse(plan, returnShape.code(), returnShape.refusal()));
                continue;
            }
            if (handler.needsReceiver() && facts.isStatic()) {
                sink.add(refuse(plan, TransformRejectionCode.INSTANCE_HANDLER_IN_STATIC_TARGET,
                        "处理器 " + plan.handler() + " 是实例方法，但目标方法 " + plan.targetSelector()
                                + " 是 static：槽 0 里不是接收者，压 ALOAD 0 只会把第一个形参当 this"));
                continue;
            }
            planned.add(new PlannedSite(
                    // matchIndex 记的是「第几个匹配」（0 基，与上游 @At(ordinal=N) 同一度量），
                    // 不是「方法里第几条指令」。此前这里传 instruction.index()，而 InjectTransform 传的是
                    // candidates.indexOf(...)：同一件事在两条变换里用了两种度量，台账上看起来像选错了落点。
                    new TransformSite(InjectionKind.REDIRECT, AtKind.INVOKE, plan.targetClass(),
                            plan.targetSelector(), at.target(), index, "", instruction.index()),
                    handler,
                    operandTypes(opcode, callTarget),
                    captured.slots(),
                    StackSpill.firstFreeSlot(plan.targetDescriptor(), facts.isStatic(),
                            locals.getOrDefault(plan.targetSelector(), 0)),
                    returnShape.cast()));
        }
    }

    /**
     * 字段读写的替换：按指令逐个核对签名，读写不许通吃。
     *
     * <p>{@code GETFIELD}/{@code PUTFIELD}/{@code GETSTATIC}/{@code PUTSTATIC} 在字节码里是四条指令，
     * 替换语义各不相同：读的处理器要<b>返回</b>字段值，写的处理器要<b>接收</b>被写的值并返回 void。
     * 一个处理器通吃两种会得到「读位置写、写位置读」——取值全错而且不会有任何异常，所以签名不符一律拒绝，
     * 拒绝理由写出实际指令与它要求的签名。
     */
    private static void replaceField(
            InjectionPlan plan,
            InjectionPoint at,
            HostScan.MethodFacts facts,
            FieldTarget field,
            HandlerMethod handler,
            Map<String, Integer> locals,
            List<PlannedSite> planned,
            List<TransformRejection> sink) {
        String key = field.describe();
        Optional<InstructionRange.Range> window = window(plan, facts, sink);
        List<HostScan.Instruction> sites = new ArrayList<>();
        for (HostScan.Instruction instruction : facts.instructions()) {
            if (window.isPresent() && instruction.key().equals(key) && matchesOpcode(at, instruction)
                    && within(window.get(), instruction)) {
                sites.add(instruction);
            }
        }
        if (sites.isEmpty()) {
            sink.add(refuse(plan, TransformRejectionCode.AT_TARGET_ABSENT_IN_METHOD,
                    "方法 " + plan.targetSelector() + " 里没有对 " + key + " 的字段访问"));
            return;
        }
        if (!countsAgree(plan, sites.size(), "FIELD " + key, sink)) {
            return;
        }
        List<Integer> selected = selectMatches(
                sites.size(), at.ordinal(), plan, "FIELD " + key, sink);
        for (int index : selected) {
            HostScan.Instruction instruction = sites.get(index);
            String expected = expectedFieldDescriptor(instruction.opcode(), field);
            CaptureSlots captured = resolveCaptures(plan, expected, handler, facts);
            if (captured.rejection().isPresent()) {
                sink.add(captured.rejection().get());
                continue;
            }
            if (!baseArgsMatch(expected, handler.descriptor())) {
                sink.add(refuse(plan, TransformRejectionCode.REDIRECT_HANDLER_DESCRIPTOR_MISMATCH,
                        "替换 " + key + "（" + opcodeName(instruction.opcode()) + "）要求处理器描述符 "
                                + expected + "，处理器 " + plan.handler() + " 却是 " + handler.descriptor()
                                + "；字段的读与写是两种语义，不能共用一个处理器"));
                continue;
            }
            ReturnShape returnShape = returnShape(handler, expected);
            if (returnShape.refused()) {
                sink.add(refuse(plan, returnShape.code(), returnShape.refusal()));
                continue;
            }
            if (handler.needsReceiver() && facts.isStatic()) {
                sink.add(refuse(plan, TransformRejectionCode.INSTANCE_HANDLER_IN_STATIC_TARGET,
                        "处理器 " + plan.handler() + " 是实例方法，但目标方法 " + plan.targetSelector()
                                + " 是 static：槽 0 里不是接收者，压 ALOAD 0 只会把第一个形参当 this"));
                continue;
            }
            planned.add(new PlannedSite(
                    new TransformSite(InjectionKind.REDIRECT, AtKind.FIELD, plan.targetClass(),
                            plan.targetSelector(), at.target(), index, "", instruction.index()),
                    handler,
                    fieldOperands(instruction.opcode(), field),
                    captured.slots(),
                    StackSpill.firstFreeSlot(plan.targetDescriptor(), facts.isStatic(),
                            locals.getOrDefault(plan.targetSelector(), 0)),
                    returnShape.cast()));
        }
    }

    /** 字段指令在栈上的操作数形状：实例访问先有接收者，写指令再多一个被写的值。 */
    private static List<Type> fieldOperands(int opcode, FieldTarget field) {
        List<Type> operands = new ArrayList<>();
        boolean isStatic = opcode == Opcodes.GETSTATIC || opcode == Opcodes.PUTSTATIC;
        if (!isStatic) {
            operands.add(Type.getObjectType(field.owner()));
        }
        if (opcode == Opcodes.PUTFIELD || opcode == Opcodes.PUTSTATIC) {
            operands.add(Type.getType(field.descriptor()));
        }
        return List.copyOf(operands);
    }

    /** 字段替换后的处理器签名：读返回字段类型、写接收被写的值并返回 void。 */
    private static String expectedFieldDescriptor(int opcode, FieldTarget field) {
        boolean isStatic = opcode == Opcodes.GETSTATIC || opcode == Opcodes.PUTSTATIC;
        String receiver = isStatic ? "" : "L" + field.owner() + ";";
        return switch (opcode) {
            case Opcodes.GETFIELD, Opcodes.GETSTATIC -> "(" + receiver + ")" + field.descriptor();
            case Opcodes.PUTFIELD, Opcodes.PUTSTATIC -> "(" + receiver + field.descriptor() + ")V";
            default -> throw new IllegalStateException("不是字段读写指令的 opcode=" + opcode
                    + " 被送到字段替换签名推导：说明前面的字段匹配漏了操作码收窄");
        };
    }

    /**
     * 核对注解自带的匹配数断言：{@code require} 是下限（上游语义：不足即硬失败），
     * {@code expect} 是作者写下的确切期望。
     *
     * <p>{@code require} 是硬下限，不足即失败——这是上游语义，不降级。
     *
     * <p>{@code expect} 按上游只是一条警告级断言，而 {@code expect = 0} 在真实制品里是「这一处允许缺席」
     * 的写法（sodium 的 {@code WindowMixin} 就写着 expect=0 而实际匹配 1 处，上游只记一条警告）。
     * 所以我们只在 {@code expect > 0} 且不符时拒绝：那时作者是在断言「这里确实有 N 处」，
     * 不符就意味着我们会改写一个他没预期的形状；{@code expect = 0} 当作许可，不拒。
     */
    /**
     * {@code @Redirect} 的 {@code slice}：把落点限定在区间内。
     *
     * <p>此前 {@code @Redirect} 的白名单里没有 {@code slice}，于是写着 slice 的真实制品（语料里
     * fabric-api / embeddium / iris 等 7 件共 16 条）整条被拒——那是<b>误杀</b>：把正常模组判死，
     * 玩家以为是模组坏了。放宽之后限制必须在<b>这里</b>真的生效，否则「放行但不读」等于悄悄丢掉作者的
     * 搜索范围，落点会从「那一段里的调用」放大到「整个方法里的调用」。
     *
     * @return 搜索窗口；端点求值失败时返回空（拒绝理由已落进 {@code sink}）
     */
    private static Optional<InstructionRange.Range> window(
            InjectionPlan plan, HostScan.MethodFacts facts, List<TransformRejection> sink) {
        Optional<dev.unimute.inject.arg.Slice> slice = plan.slice();
        if (slice.isEmpty()) {
            return Optional.of(new InstructionRange.Range(0, Math.max(facts.instructionCount() - 1, 0), ""));
        }
        InstructionRange.Result resolved = InstructionRange.resolve(facts, slice);
        if (resolved instanceof InstructionRange.Result.Failed failed) {
            sink.add(refuse(plan, codeOf(failed.problem()), "slice " + slice.get().describe() + " 求值失败："
                    + failed.detail()));
            return Optional.empty();
        }
        return Optional.of(((InstructionRange.Result.Resolved) resolved).range());
    }

    /** slice 端点求值失败的原因对应哪个拒绝码：三种原因不许并成一条。 */
    private static TransformRejectionCode codeOf(InstructionRange.Problem problem) {
        return switch (problem) {
            case REVERSED -> TransformRejectionCode.SLICE_REVERSED;
            case ENDPOINT_NOT_UNIQUE -> TransformRejectionCode.SLICE_ENDPOINT_NOT_UNIQUE;
            case ENDPOINT_UNMATCHED -> TransformRejectionCode.SLICE_ENDPOINT_UNMATCHED;
            case ENDPOINT_UNSUPPORTED -> TransformRejectionCode.MIXIN_SLICE_UNSUPPORTED;
        };
    }

    private static boolean within(InstructionRange.Range window, HostScan.Instruction instruction) {
        return instruction.index() >= window.from() && instruction.index() <= window.to();
    }

    private static boolean countsAgree(
            InjectionPlan plan, int matches, String subject, List<TransformRejection> sink) {
        if (plan.require().isPresent() && matches < plan.require().getAsInt()) {
            sink.add(refuse(plan, TransformRejectionCode.REDIRECT_REQUIRE_UNMET,
                    subject + " 只匹配到 " + matches + " 处，注解要求至少 " + plan.require().getAsInt()
                            + " 处；不足即失败是上游语义，不降级"));
            return false;
        }
        if (plan.expect().isPresent() && plan.expect().getAsInt() > 0 && matches != plan.expect().getAsInt()) {
            sink.add(refuse(plan, TransformRejectionCode.REDIRECT_EXPECT_MISMATCH,
                    subject + " 实际匹配 " + matches + " 处，注解断言 expect=" + plan.expect().getAsInt()
                            + "；落点与作者预期不符时不改写"));
            return false;
        }
        return true;
    }

    /** 处理器的形参能不能被拆成「被替换指令那几位」+「目标方法形参的前若干位」。 */
    private static boolean baseArgsMatch(String expected, String actual) {
        Type[] wanted = Type.getArgumentTypes(expected);
        Type[] given = Type.getArgumentTypes(actual);
        if (given.length < wanted.length) {
            return false;
        }
        for (int i = 0; i < wanted.length; i++) {
            if (!given[i].equals(wanted[i])) {
                return false;
            }
        }
        return true;
    }

    /**
     * 返回值这一位，上游 {@code Injector#validateParams} 里那一行 {@code checkCoerce(-1, ...)}。
     *
     * <p>三种结局：类型相同就原样透传；处理器方法标了 {@code @Coerce} 且声明的返回类型是目标类型的父类型，
     * 就放行并在调用后补一次 {@code CHECKCAST}（上游 {@code RedirectInjector:407} 就是这么发的）；其余一律拒绝。
     * 上游在这一档抛 {@code InvalidInjectionException}，我们换成带码拒绝，并把是哪一种写进理由。
     *
     * @param castDescriptor 需要补 {@code CHECKCAST} 时的目标描述符；{@code null} 表示不用补
     * @param refusal        非 {@code null} 表示拒绝理由
     */
    private record ReturnShape(String castDescriptor, TransformRejectionCode code, String refusal) {

        static ReturnShape pass(String castDescriptor) {
            return new ReturnShape(castDescriptor, null, null);
        }

        static ReturnShape refuse(TransformRejectionCode code, String reason) {
            return new ReturnShape(null, code, reason);
        }

        boolean refused() {
            return refusal != null;
        }

        Optional<String> cast() {
            return Optional.ofNullable(castDescriptor);
        }
    }

    private static ReturnShape returnShape(HandlerMethod handler, String expectedDescriptor) {
        Type expected = Type.getReturnType(expectedDescriptor);
        if (handler.returnMatches(expected)) {
            return ReturnShape.pass(null);
        }
        if (handler.returnCoercible(expected)) {
            return ReturnShape.pass(handler.returnCast(expected).orElse(null));
        }
        // 标了 @Coerce 而我们宽度不认，归我方债：上游有类层级表，能放行，模组没写错。
        boolean cited = handler.returnCoerced();
        return ReturnShape.refuse(
                cited
                        ? TransformRejectionCode.HANDLER_COERCION_UNSUPPORTED
                        : TransformRejectionCode.REDIRECT_HANDLER_DESCRIPTOR_MISMATCH,
                "处理器 " + handler.name() + " 声明返回 " + handler.returnType().getDescriptor()
                        + "，被替换的位置要 " + expected.getDescriptor()
                        + (cited
                                ? "：方法上标了 @Coerce，但这个宽度要类层级表才判得了，我们没有那张表"
                                : "：上游这里要求方法上标 @Coerce，否则算签名错误"));
    }

    /**
     * 处理器多出来的尾部形参各自从哪儿取值。
     *
     * <p>上游语义（{@code Injector#validateParams} + {@code RedirectInjector#injectAtInvoke}）：处理器形参先
     * 吃掉被替换指令要求的那几位，剩下的<b>按顺序逐个接收目标方法的形参</b>，从形参槽里读出来再压栈。
     * 所以这里核对的是「尾部形参 == 目标方法形参的前 N 位」，并把每个形参换算成它的局部变量槽。
     *
     * <p>返回空表示这条计划被判死（拒绝已落进 {@code sink}），调用方跳过本处即可。数量超出、类型不符、
     * 需要类型转换的一律落在 {@link TransformRejectionCode#REDIRECT_HANDLER_CAPTURE_MISMATCH}：
     * 我们不做 {@code @Coerce} 那种隐式转换，静默转换会把错的实参递给处理器。
     */
    private static CaptureSlots resolveCaptures(
            InjectionPlan plan, String expected, HandlerMethod handler, HostScan.MethodFacts facts) {
        Type[] required;
        Type[] given;
        try {
            required = Type.getArgumentTypes(expected);
            given = Type.getArgumentTypes(handler.descriptor());
        } catch (RuntimeException malformed) {
            return CaptureSlots.refused(refuse(plan, TransformRejectionCode.REDIRECT_HANDLER_DESCRIPTOR_MISMATCH,
                    "处理器 " + plan.handler() + " 的描述符解析不了: " + malformed.getMessage()
                            + "；解析不出来的签名不能被当作「没有捕获位」放过去"));
        }
        int extra = given.length - required.length;
        if (extra <= 0) {
            return CaptureSlots.of(List.of());
        }
        Type[] targetArgs;
        try {
            targetArgs = Type.getArgumentTypes(plan.targetDescriptor());
        } catch (RuntimeException malformed) {
            return CaptureSlots.refused(refuse(plan, TransformRejectionCode.AT_TARGET_MALFORMED,
                    "计划里的目标描述符 " + plan.targetDescriptor() + " 解析不了: " + malformed.getMessage()));
        }
        List<CaptureLoad> slots = argumentSlots(targetArgs, facts.isStatic());
        if (extra > slots.size()) {
            return CaptureSlots.refused(refuse(plan, TransformRejectionCode.REDIRECT_HANDLER_CAPTURE_MISMATCH,
                    "处理器 " + plan.handler() + " 在被替换指令要求的 " + required.length + " 位之外多出 " + extra
                            + " 位形参，而目标方法 " + plan.targetSelector() + " 只有 " + slots.size()
                            + " 个形参可捕获；上游约定是「多出的形参按顺序逐个接收目标方法形参」，"
                            + "多出来的这几位没有对应物"));
        }
        List<CaptureLoad> captured = new ArrayList<>(extra);
        for (int i = 0; i < extra; i++) {
            Type wanted = slots.get(i).type();
            if (!given[required.length + i].equals(wanted)) {
                return CaptureSlots.refused(refuse(plan, TransformRejectionCode.REDIRECT_HANDLER_CAPTURE_MISMATCH,
                        "处理器 " + plan.handler() + " 的第 " + (required.length + i) + " 位形参是 "
                                + given[required.length + i].getClassName() + "，目标方法 " + plan.targetSelector()
                                + " 的第 " + i + " 个形参却是 " + wanted.getClassName()
                                + "：捕获位按顺序逐个对应目标形参，类型不符时本变换器不做隐式转换"));
            }
            captured.add(slots.get(i));
        }
        return CaptureSlots.of(List.copyOf(captured));
    }

    /**
     * 目标方法的形参各自落在哪个局部变量槽。
     *
     * <p>槽号按 JVM 规则累加：实例方法的槽 0 是 {@code this}，所以形参从 1 起；{@code long}/{@code double}
     * 占两槽。读错槽号不会报错，只会把另一个变量的值悄悄递给处理器，所以这里一次算全、按位置取。
     */
    private static List<CaptureLoad> argumentSlots(Type[] arguments, boolean isStatic) {
        List<CaptureLoad> slots = new ArrayList<>(arguments.length);
        int slot = isStatic ? 0 : 1;
        for (Type argument : arguments) {
            slots.add(new CaptureLoad(argument, slot));
            slot += argument.getSize();
        }
        return List.copyOf(slots);
    }

    /** 按类型选装载指令：引用与数组走 {@code ALOAD}，四种基本类型各有自己的装载指令。 */
    private static void emitLoad(MethodVisitor visitor, CaptureLoad capture) {
        int opcode = switch (capture.type().getSort()) {
            case Type.BOOLEAN, Type.BYTE, Type.CHAR, Type.SHORT, Type.INT -> Opcodes.ILOAD;
            case Type.LONG -> Opcodes.LLOAD;
            case Type.FLOAT -> Opcodes.FLOAD;
            case Type.DOUBLE -> Opcodes.DLOAD;
            case Type.ARRAY, Type.OBJECT -> Opcodes.ALOAD;
            default -> throw new IllegalStateException("描述符里出现了不能做局部变量的类型 "
                    + capture.type() + "：只可能是方法类型或 void，而形参不可能是这两种");
        };
        visitor.visitVarInsn(opcode, capture.slot());
    }

    /** {@code @At.opcode} 收窄：没写就是全收，写了只收那个操作码的指令。 */
    private static boolean matchesOpcode(InjectionPoint at, HostScan.Instruction instruction) {
        return at.opcode().isEmpty() || at.opcode().getAsInt() == instruction.opcode();
    }

    /** 字段目标：owner、名字、描述符。{@code describe()} 与 {@link HostScan} 记录的键一致。 */
    private record FieldTarget(String owner, String name, String descriptor) {

        String describe() {
            return "L" + owner + ";" + name + ":" + descriptor;
        }

        static Optional<FieldTarget> parse(String literal) {
            String text = literal.trim().replace('.', '/');
            int semicolon = text.indexOf(';');
            int colon = text.indexOf(':');
            if (!text.startsWith("L") || semicolon < 0 || colon < semicolon || colon == text.length() - 1) {
                return Optional.empty();
            }
            return Optional.of(new FieldTarget(
                    text.substring(1, semicolon),
                    text.substring(semicolon + 1, colon),
                    text.substring(colon + 1)));
        }
    }

    /** 被替换调用在栈上的操作数形状：实例调用先有接收者，再逐位实参。 */
    private static List<Type> operandTypes(int opcode, AtTarget callTarget) {
        List<Type> operands = new ArrayList<>();
        if (opcode != Opcodes.INVOKESTATIC) {
            operands.add(Type.getObjectType(callTarget.owner()));
        }
        operands.addAll(List.of(Type.getArgumentTypes(callTarget.descriptor())));
        return List.copyOf(operands);
    }

    /**
     * 替换后的调用应该是什么描述符。
     *
     * <p>实例调用把接收者变成第一个参数；静态调用不加接收者。其它差异会被栈帧检查抓住，所以这里只做
     * "接收者是否在栈上"这一件事。
     */
    private static String expectedDescriptor(int opcode, AtTarget callTarget) {
        if (opcode == Opcodes.INVOKESTATIC) {
            return callTarget.descriptor();
        }
        return "(" + "L" + callTarget.owner() + ";" + callTarget.descriptor().substring(1);
    }

    private static List<Integer> selectMatches(
            int matches, OptionalInt ordinal, InjectionPlan plan, String subject, List<TransformRejection> sink) {
        if (ordinal.isEmpty()) {
            List<Integer> all = new ArrayList<>(matches);
            for (int index = 0; index < matches; index++) {
                all.add(index);
            }
            return all;
        }
        int wanted = ordinal.getAsInt();
        if (wanted <= -1) {
            // 上游 At.java:174-185：ordinal 属于该注入点自己匹配出来的列表，-1 不改变行为、返回全部匹配。
            // 显式写 ordinal=-1 必须与不写等价（矩阵 B02），不是「从尾部倒数」。
            List<Integer> all = new ArrayList<>(matches);
            for (int index = 0; index < matches; index++) {
                all.add(index);
            }
            return all;
        }
        if (wanted >= matches) {
            // 「这一轮没找到这个目标」，不是「选错落点」：交给 require/expect 的计数规则（require=0 安静跳过）。
            // 绝不挪到相邻指令上——那会注入「成功」但打在没人走的位置。
            sink.add(refuse(plan, TransformRejectionCode.AT_TARGET_ABSENT_IN_METHOD,
                    subject + " 只有 " + matches + " 处命中，ordinal=" + wanted + " 这一轮没有目标"));
            return List.of();
        }
        return List.of(wanted);
    }

    private static Set<String> watchedTargets(List<InjectionPlan> plans) {
        Set<String> targets = new TreeSet<>();
        for (InjectionPlan plan : plans) {
            if (plan.kind() != InjectionKind.REDIRECT) {
                continue;
            }
            Optional<InjectionPoint> at = plan.at();
            if (at.isPresent() && at.get().kind() == AtKind.INVOKE) {
                at.get().target().flatMap(AtTarget::parse).ifPresent(target -> targets.add(target.describe()));
            }
        }
        return targets;
    }

    private static String opcodeName(int opcode) {
        if (opcode == Opcodes.INVOKEVIRTUAL) {
            return "INVOKEVIRTUAL";
        }
        if (opcode == Opcodes.INVOKESTATIC) {
            return "INVOKESTATIC";
        }
        if (opcode == Opcodes.INVOKESPECIAL) {
            return "INVOKESPECIAL";
        }
        if (opcode == Opcodes.INVOKEINTERFACE) {
            return "INVOKEINTERFACE";
        }
        return "opcode=" + opcode;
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

    /**
     * 一处已判定可换的调用：写入点记录 + 处理器 + 被替换调用在栈上的操作数形状 + 按位捕获的目标形参。
     *
     * @param spillBase 实例处理器搬运操作数时的第一个临时槽，排在目标方法自己的 {@code max_locals} 之后
     */
    private record PlannedSite(
            TransformSite site,
            HandlerMethod handler,
            List<Type> operands,
            List<CaptureLoad> captures,
            int spillBase,
            Optional<String> returnCast) {}

    /** 一个捕获位：目标方法某个形参的类型与它的局部变量槽。 */
    private record CaptureLoad(Type type, int slot) {}

    /** 捕获位解析结果：成功时给出「从哪个槽读什么类型」，失败时带着已构造好的拒绝记录由调用方落进 sink。 */
    private record CaptureSlots(List<CaptureLoad> slots, Optional<TransformRejection> rejection) {

        static CaptureSlots of(List<CaptureLoad> slots) {
            return new CaptureSlots(slots, Optional.empty());
        }

        static CaptureSlots refused(TransformRejection rejection) {
            return new CaptureSlots(List.of(), Optional.of(rejection));
        }
    }

    /** 只给已判定要改的方法挂上替换器，其余方法原样透传。 */
    private static final class RedirectingClassVisitor extends ClassVisitor {

        private final Map<String, List<PlannedSite>> byMember;

        private RedirectingClassVisitor(ClassVisitor delegate, Map<String, List<PlannedSite>> byMember) {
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
            return new RedirectingMethodVisitor(plain, planned, (access & Opcodes.ACC_STATIC) != 0, descriptor);
        }
    }

    /**
     * 在写入流上把选中的调用换成处理器调用，其余调用原样透传。
     *
     * <p>站点按 {@link HostScan.Instruction#index()} 绝对序号登记，而这个序号在 HostScan 里由
     * 「每一条指令都记一笔」得来（字段、方法、跳转、取常量都算）。所以这里的 {@code ordinal}
     * 必须按同一套回调逐条递增：少记一条，后面所有站点的序号就整体错位，替换会落到隔壁指令上。
     */
    private static final class RedirectingMethodVisitor extends MethodVisitor {

        private final Map<String, Map<Integer, PlannedSite>> replacements = new TreeMap<>();
        private final Map<String, Map<Integer, PlannedSite>> fieldReplacements = new TreeMap<>();
        private final boolean staticMethod;
        private final String methodDescriptor;
        private int ordinal;

        private RedirectingMethodVisitor(
                MethodVisitor delegate, List<PlannedSite> planned, boolean staticMethod, String methodDescriptor) {
            super(Opcodes.ASM9, delegate);
            this.staticMethod = staticMethod;
            this.methodDescriptor = methodDescriptor;
            for (PlannedSite site : planned) {
                Map<String, Map<Integer, PlannedSite>> destination =
                        site.site().atKind() == AtKind.FIELD ? fieldReplacements : replacements;
                destination
                        .computeIfAbsent(site.site().atTarget().orElseThrow(), unused -> new TreeMap<>())
                        .put(site.site().insnIndex(), site);
            }
        }

        /**
         * 就地换成处理器调用：静态处理器一条 {@code INVOKESTATIC}；实例处理器先把操作数搬开再压 {@code this}。
         *
         * <p>捕获位一律在操作数之后压栈——处理器形参的次序是「被替换指令那几位 + 目标方法形参」，而捕获值来自
         * 目标方法的形参槽，与栈上已有的操作数互不相干；{@link StackSpill} 的临时槽从方法用过的槽之后起算，
         * 不会踩到这些形参槽。
         */
        private void emitReplacement(PlannedSite site) {
            if (site.handler().needsReceiver()) {
                StackSpill spill = StackSpill.of(site.operands(), site.spillBase());
                spill.store(mv);
                mv.visitVarInsn(Opcodes.ALOAD, 0);
                spill.load(mv);
            }
            for (CaptureLoad capture : site.captures()) {
                emitLoad(mv, capture);
            }
            if (site.handler().needsReceiver()) {
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, site.handler().owner(), site.handler().name(),
                        site.handler().descriptor(), false);
            } else {
                site.handler().emitInvocation(mv);
            }
            // 处理器声明返回目标类型的父类型（@Coerce）时，落下来的静态类型比调用点要的宽：
            // 不补这一步，校验器判的是「找到 Object、要 Flag」，整个类加载失败。
            site.returnCast().ifPresent(descriptor ->
                    mv.visitTypeInsn(Opcodes.CHECKCAST, Type.getType(descriptor).getInternalName()));
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            int at = ordinal++;
            PlannedSite site = lookup(fieldReplacements.get("L" + owner + ";" + name + ":" + descriptor), at);
            if (site == null) {
                super.visitFieldInsn(opcode, owner, name, descriptor);
                return;
            }
            emitReplacement(site);
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            int at = ordinal++;
            PlannedSite site = lookup(replacements.get("L" + owner + ";" + name + descriptor), at);
            if (site == null) {
                super.visitMethodInsn(opcode, owner, name, descriptor, isInterface);
                return;
            }
            emitReplacement(site);
        }

        private static PlannedSite lookup(Map<Integer, PlannedSite> sites, int ordinal) {
            return sites == null ? null : sites.get(ordinal);
        }

        @Override
        public void visitInsn(int opcode) {
            ordinal++;
            super.visitInsn(opcode);
        }

        @Override
        public void visitIntInsn(int opcode, int operand) {
            ordinal++;
            super.visitIntInsn(opcode, operand);
        }

        @Override
        public void visitVarInsn(int opcode, int varIndex) {
            ordinal++;
            super.visitVarInsn(opcode, varIndex);
        }

        @Override
        public void visitTypeInsn(int opcode, String type) {
            ordinal++;
            super.visitTypeInsn(opcode, type);
        }

        @Override
        public void visitInvokeDynamicInsn(String name, String descriptor, Handle handle, Object... arguments) {
            ordinal++;
            super.visitInvokeDynamicInsn(name, descriptor, handle, arguments);
        }

        @Override
        public void visitJumpInsn(int opcode, Label label) {
            ordinal++;
            super.visitJumpInsn(opcode, label);
        }

        @Override
        public void visitLdcInsn(Object value) {
            ordinal++;
            super.visitLdcInsn(value);
        }

        @Override
        public void visitIincInsn(int varIndex, int increment) {
            ordinal++;
            super.visitIincInsn(varIndex, increment);
        }

        @Override
        public void visitTableSwitchInsn(int min, int max, Label defaultLabel, Label... labels) {
            ordinal++;
            super.visitTableSwitchInsn(min, max, defaultLabel, labels);
        }

        @Override
        public void visitLookupSwitchInsn(Label defaultLabel, int[] keys, Label[] labels) {
            ordinal++;
            super.visitLookupSwitchInsn(defaultLabel, keys, labels);
        }

        @Override
        public void visitMultiANewArrayInsn(String descriptor, int numDimensions) {
            ordinal++;
            super.visitMultiANewArrayInsn(descriptor, numDimensions);
        }
    }
}
