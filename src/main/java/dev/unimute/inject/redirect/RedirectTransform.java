package dev.unimute.inject.redirect;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.InjectionKind;
import dev.unimute.inject.InjectionPlan;
import dev.unimute.inject.InjectionPoint;
import dev.unimute.inject.injectAt.AtTarget;
import dev.unimute.inject.injectAt.HandlerLookup;
import dev.unimute.inject.injectAt.HandlerMethod;
import dev.unimute.inject.injectAt.HostScan;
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
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        reader.accept(new RedirectingClassVisitor(writer, byMember), 0);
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
        if (at.get().kind() != AtKind.INVOKE) {
            sink.add(refuse(plan, TransformRejectionCode.REDIRECT_AT_KIND_UNSUPPORTED,
                    "v1 的 @Redirect 变换只换方法调用（INVOKE），收到 " + at.get().kind()
                            + "；字段访问与对象构造需要另一套指令改写路径"));
            return;
        }
        Optional<String> literal = at.get().target();
        if (literal.isEmpty()) {
            sink.add(refuse(plan, TransformRejectionCode.AT_TARGET_MISSING,
                    "INVOKE 重定向没有 target，无法确定要替换哪个调用"));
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
            replace(plan, at.get(), facts.get(), callTarget, handler.get(), planned, sink);
        }
    }

    private static void replace(
            InjectionPlan plan,
            InjectionPoint at,
            HostScan.MethodFacts facts,
            AtTarget callTarget,
            HandlerMethod handler,
            List<PlannedSite> planned,
            List<TransformRejection> sink) {
        int matches = facts.invoked(callTarget.describe());
        if (matches == 0) {
            sink.add(refuse(plan, TransformRejectionCode.AT_TARGET_ABSENT_IN_METHOD,
                    "方法 " + plan.targetSelector() + " 里没有对 " + callTarget.describe() + " 的调用"));
            return;
        }
        List<Integer> opcodes = facts.opcodes(callTarget.describe());
        List<Integer> selected = selectMatches(matches, at.ordinal(), plan, "INVOKE " + callTarget.describe(), sink);
        for (int index : selected) {
            int opcode = opcodes.get(index);
            String expected = expectedDescriptor(opcode, callTarget);
            if (!expected.equals(handler.descriptor())) {
                sink.add(refuse(plan, TransformRejectionCode.REDIRECT_HANDLER_DESCRIPTOR_MISMATCH,
                        "替换 " + callTarget.describe() + "（" + opcodeName(opcode) + "）要求处理器描述符 "
                                + expected + "，处理器 " + plan.handler() + " 却是 " + handler.descriptor()));
                continue;
            }
            if (handler.needsReceiver() && facts.isStatic()) {
                sink.add(refuse(plan, TransformRejectionCode.INSTANCE_HANDLER_IN_STATIC_TARGET,
                        "处理器 " + plan.handler() + " 是实例方法，但目标方法 " + plan.targetSelector()
                                + " 是 static：槽 0 里不是接收者，压 ALOAD 0 只会把第一个形参当 this"));
                continue;
            }
            planned.add(new PlannedSite(
                    new TransformSite(InjectionKind.REDIRECT, AtKind.INVOKE, plan.targetClass(),
                            plan.targetSelector(), at.target(), index),
                    handler,
                    operandTypes(opcode, callTarget)));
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

    /** 一处已判定可换的调用：写入点记录 + 处理器 + 被替换调用在栈上的操作数形状。 */
    private record PlannedSite(TransformSite site, HandlerMethod handler, List<Type> operands) {}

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

    /** 在写入流上把选中的调用换成处理器调用，其余调用原样透传。 */
    private static final class RedirectingMethodVisitor extends MethodVisitor {

        private final Map<String, Map<Integer, PlannedSite>> replacements = new TreeMap<>();
        private final Map<String, Integer> seen = new TreeMap<>();
        private final boolean staticMethod;
        private final String methodDescriptor;

        private RedirectingMethodVisitor(
                MethodVisitor delegate, List<PlannedSite> planned, boolean staticMethod, String methodDescriptor) {
            super(Opcodes.ASM9, delegate);
            this.staticMethod = staticMethod;
            this.methodDescriptor = methodDescriptor;
            for (PlannedSite site : planned) {
                replacements
                        .computeIfAbsent(site.site().atTarget().orElseThrow(), unused -> new TreeMap<>())
                        .put(site.site().matchIndex(), site);
            }
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            String key = "L" + owner + ";" + name + descriptor;
            Map<Integer, PlannedSite> sites = replacements.get(key);
            if (sites == null) {
                super.visitMethodInsn(opcode, owner, name, descriptor, isInterface);
                return;
            }
            int index = seen.getOrDefault(key, 0);
            seen.put(key, index + 1);
            PlannedSite site = sites.get(index);
            if (site == null) {
                super.visitMethodInsn(opcode, owner, name, descriptor, isInterface);
                return;
            }
            if (!site.handler().needsReceiver()) {
                site.handler().emitInvocation(mv);
                return;
            }
            StackSpill spill =
                    StackSpill.of(site.operands(), StackSpill.firstFreeSlot(methodDescriptor, staticMethod));
            spill.store(mv);
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            spill.load(mv);
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, site.handler().owner(), site.handler().name(),
                    site.handler().descriptor(), false);
        }
    }
}
