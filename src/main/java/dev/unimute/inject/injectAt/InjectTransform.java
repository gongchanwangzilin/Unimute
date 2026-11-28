package dev.unimute.inject.injectAt;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.InjectionKind;
import dev.unimute.inject.InjectionPlan;
import dev.unimute.inject.InjectionPoint;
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
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * {@code @Inject} 的字节码落地：把计划里的处理器调用写进宿主方法。
 *
 * <p>v1 落 {@code HEAD}、{@code RETURN}、{@code INVOKE} 三个注入点，处理器必须是 {@code ()V}：
 *
 * <ul>
 *   <li>{@code HEAD} —— 在方法第一条真实指令前插入处理器调用（落在 {@code visitCode} 之后）；</li>
 *   <li>{@code RETURN} —— 在每一条 {@code xRETURN} 前插入；捕获返回值要搬运栈上值，v1 不实现，
 *       这类处理器形状按 {@link TransformRejectionCode#INJECT_HANDLER_SHAPE_UNSUPPORTED} 拒绝；</li>
 *   <li>{@code INVOKE} —— 在匹配 {@code at.target} 的调用指令前插入；{@code at.target} 的 owner 不按包名
 *       过滤，非 Minecraft 包的目标同样命中。</li>
 * </ul>
 *
 * <p>插入的都是无参 {@code INVOKESTATIC}：不消耗也不产出栈上值，所以原有 {@code max_stack} 与栈帧表都继续
 * 成立，输出用 {@code ClassWriter(0)} 原样搬运，不重算。
 *
 * <p>{@code TAIL}、{@code FIELD}、{@code NEW} 等注入点不在能力内，一律按
 * {@link TransformRejectionCode#AT_KIND_UNSUPPORTED} 拒绝——不会静默换成一个近似位置。
 *
 * <p>{@code ordinal} 口径：未声明表示"所有命中都注入"；{@code 0} 起表示"只注入第 N 处"；负数需要从尾部
 * 倒数，本变换器不实现，按 {@link TransformRejectionCode#ORDINAL_NEGATIVE_UNSUPPORTED} 拒绝。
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
        Optional<HandlerMethod> handler = HandlerLookup.resolve(handlers, plan, scan.className(), sink);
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
        if (!"()V".equals(handler.descriptor())) {
            sink.add(refuse(plan, TransformRejectionCode.INJECT_HANDLER_SHAPE_UNSUPPORTED,
                    "v1 只把无参 void 处理器写进注入点，处理器 " + plan.handler()
                            + " 的描述符是 " + handler.descriptor() + "；搬运参数或返回值不在本变换器能力内"));
            return;
        }
        switch (at.kind()) {
            case HEAD -> {
                List<Integer> selected = selectMatches(1, at.ordinal(), plan, "HEAD 注入点", sink);
                for (int index : selected) {
                    planned.add(new PlannedSite(
                            new TransformSite(InjectionKind.INJECT, AtKind.HEAD, plan.targetClass(),
                                    plan.targetSelector(), Optional.empty(), index),
                            handler));
                }
            }
            case RETURN -> {
                if (facts.returnCount() == 0) {
                    sink.add(refuse(plan, TransformRejectionCode.AT_TARGET_ABSENT_IN_METHOD,
                            "方法 " + plan.targetSelector() + " 里没有 return 指令"));
                    return;
                }
                List<Integer> selected = selectMatches(facts.returnCount(), at.ordinal(), plan, "RETURN 注入点", sink);
                for (int index : selected) {
                    planned.add(new PlannedSite(
                            new TransformSite(InjectionKind.INJECT, AtKind.RETURN, plan.targetClass(),
                                    plan.targetSelector(), Optional.empty(), index),
                            handler));
                }
            }
            case INVOKE -> resolveInvoke(plan, at, facts, handler, planned, sink);
            default -> sink.add(refuse(plan, TransformRejectionCode.AT_KIND_UNSUPPORTED,
                    "v1 的 @Inject 变换只落 HEAD / RETURN / INVOKE，收到 " + at.kind()));
        }
    }

    private static void resolveInvoke(
            InjectionPlan plan,
            InjectionPoint at,
            HostScan.MethodFacts facts,
            HandlerMethod handler,
            List<PlannedSite> planned,
            List<TransformRejection> sink) {
        Optional<String> literal = at.target();
        if (literal.isEmpty()) {
            sink.add(refuse(plan, TransformRejectionCode.AT_TARGET_MISSING,
                    "INVOKE 注入点没有 target，无法确定要盯住哪个调用"));
            return;
        }
        Optional<AtTarget> parsed = AtTarget.parse(literal.get());
        if (parsed.isEmpty()) {
            sink.add(refuse(plan, TransformRejectionCode.AT_TARGET_MALFORMED,
                    "at.target=\"" + literal.get() + "\" 不是 L<owner>;<name><descriptor> 形态"));
            return;
        }
        AtTarget invokeTarget = parsed.get();
        int matches = facts.invoked(invokeTarget.describe());
        if (matches == 0) {
            sink.add(refuse(plan, TransformRejectionCode.AT_TARGET_ABSENT_IN_METHOD,
                    "方法 " + plan.targetSelector() + " 里没有对 " + invokeTarget.describe() + " 的调用"));
            return;
        }
        List<Integer> selected = selectMatches(matches, at.ordinal(), plan, "INVOKE " + invokeTarget.describe(), sink);
        for (int index : selected) {
            planned.add(new PlannedSite(
                    new TransformSite(InjectionKind.INJECT, AtKind.INVOKE, plan.targetClass(),
                            plan.targetSelector(), literal, index),
                    handler));
        }
    }

    /**
     * 按 {@code ordinal} 挑出命中下标。
     *
     * @param matches 实际命中数（调用方已保证大于 0）
     * @return 选中下标，升序；口径不成立时向 {@code sink} 落一条拒绝并返回空列表
     */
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
        if (wanted < 0) {
            sink.add(refuse(plan, TransformRejectionCode.ORDINAL_NEGATIVE_UNSUPPORTED,
                    subject + " 的 ordinal=" + wanted + " 需要从尾部倒数，本变换器不实现这种语义"));
            return List.of();
        }
        if (wanted >= matches) {
            sink.add(refuse(plan, TransformRejectionCode.ORDINAL_OUT_OF_RANGE,
                    subject + " 只有 " + matches + " 处命中，ordinal=" + wanted + " 超出范围"));
            return List.of();
        }
        return List.of(wanted);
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
        }
        return targets;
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

    /** 一处已判定可写的插入：写入点记录 + 处理器。 */
    private record PlannedSite(TransformSite site, HandlerMethod handler) {}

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

    /** 按注入点在写入流上落处理器调用：HEAD 落在 visitCode 之后，RETURN/INVOKE 落在命中指令之前。 */
    private static final class InjectingMethodVisitor extends MethodVisitor {

        private final List<HandlerMethod> head = new ArrayList<>();
        private final Map<Integer, List<HandlerMethod>> returns = new TreeMap<>();
        private final Map<String, Map<Integer, List<HandlerMethod>>> invocations = new TreeMap<>();
        private final Map<String, Integer> seen = new TreeMap<>();
        private int returnIndex;

        private InjectingMethodVisitor(MethodVisitor delegate, List<PlannedSite> planned) {
            super(Opcodes.ASM9, delegate);
            for (PlannedSite site : planned) {
                group(site);
            }
        }

        @Override
        public void visitCode() {
            super.visitCode();
            emit(head);
        }

        @Override
        public void visitInsn(int opcode) {
            if (opcode >= Opcodes.IRETURN && opcode <= Opcodes.RETURN) {
                emit(returns.getOrDefault(returnIndex, List.of()));
                returnIndex++;
            }
            super.visitInsn(opcode);
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            String key = "L" + owner + ";" + name + descriptor;
            int index = seen.getOrDefault(key, 0);
            Map<Integer, List<HandlerMethod>> sites = invocations.get(key);
            if (sites != null) {
                emit(sites.getOrDefault(index, List.of()));
                seen.put(key, index + 1);
            }
            super.visitMethodInsn(opcode, owner, name, descriptor, isInterface);
        }

        private void group(PlannedSite planned) {
            TransformSite site = planned.site();
            switch (site.atKind()) {
                case HEAD -> head.add(planned.handler());
                case RETURN -> returns
                        .computeIfAbsent(site.matchIndex(), unused -> new ArrayList<>())
                        .add(planned.handler());
                case INVOKE -> invocations
                        .computeIfAbsent(site.atTarget().orElseThrow(), unused -> new TreeMap<>())
                        .computeIfAbsent(site.matchIndex(), unused -> new ArrayList<>())
                        .add(planned.handler());
                default -> throw new IllegalStateException(
                        "注入变换不支持注入点 " + site.atKind() + "，resolve 阶段应当已经拒绝");
            }
        }

        private void emit(List<HandlerMethod> handlers) {
            for (HandlerMethod handler : handlers) {
                handler.emitInvocation(mv);
            }
        }
    }
}
