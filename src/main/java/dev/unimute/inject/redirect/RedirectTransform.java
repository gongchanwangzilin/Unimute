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
                replaceField(plan, at.get(), facts.get(), field.get(), readHandler.get(), planned, sink);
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
        List<HostScan.Instruction> sites = new ArrayList<>();
        for (HostScan.Instruction instruction : facts.instructions()) {
            if (instruction.key().equals(callTarget.describe())) {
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
            List<Type> captures = captureTail(expected, handler.descriptor());
            if (!captures.isEmpty()) {
                sink.add(refuse(plan, TransformRejectionCode.REDIRECT_HANDLER_CAPTURE_UNSUPPORTED,
                        "替换 " + callTarget.describe() + "（" + opcodeName(opcode) + "）要求处理器描述符 "
                                + expected + "，处理器 " + plan.handler() + " 多出 " + captures.size()
                                + " 位捕获形参 " + captures + "（上游 @Local / @Local(argsOnly) 的捕获位）："
                                + "本变换器还没实现按捕获位读局部变量槽，按位截断会把错的实参递给处理器，"
                                + "所以整条计为「我们还没做到」，不是模组描述符写错"));
                continue;
            }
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
                            plan.targetSelector(), at.target(), instruction.index()),
                    handler,
                    operandTypes(opcode, callTarget)));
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
            List<PlannedSite> planned,
            List<TransformRejection> sink) {
        String key = field.describe();
        List<HostScan.Instruction> sites = new ArrayList<>();
        for (HostScan.Instruction instruction : facts.instructions()) {
            if (instruction.key().equals(key) && matchesOpcode(at, instruction)) {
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
            List<Type> captures = captureTail(expected, handler.descriptor());
            if (!captures.isEmpty()) {
                sink.add(refuse(plan, TransformRejectionCode.REDIRECT_HANDLER_CAPTURE_UNSUPPORTED,
                        "替换 " + key + "（" + opcodeName(instruction.opcode()) + "）要求处理器描述符 "
                                + expected + "，处理器 " + plan.handler() + " 多出 " + captures.size()
                                + " 位捕获形参 " + captures + "（上游 @Local / @Local(argsOnly) 的捕获位）："
                                + "本变换器还没实现按捕获位读局部变量槽，所以整条计为「我们还没做到」"));
                continue;
            }
            if (!expected.equals(handler.descriptor())) {
                sink.add(refuse(plan, TransformRejectionCode.REDIRECT_HANDLER_DESCRIPTOR_MISMATCH,
                        "替换 " + key + "（" + opcodeName(instruction.opcode()) + "）要求处理器描述符 "
                                + expected + "，处理器 " + plan.handler() + " 却是 " + handler.descriptor()
                                + "；字段的读与写是两种语义，不能共用一个处理器"));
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
                            plan.targetSelector(), at.target(), instruction.index()),
                    handler,
                    fieldOperands(instruction.opcode(), field)));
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

    /**
     * 处理器比要求多出来的尾部形参，是不是上游的 {@code @Local} 捕获位。
     *
     * <p>判据是结构化的：被替换指令要求的形参是处理器形参的前缀，且后面还有。Mixin 的捕获形参一律写在
     * 目标形参之后，所以「前缀相同 + 有后缀」就只能是捕获位，不可能是描述符写错。返回空表示不是这种形态，
     * 由调用方按 {@code REDIRECT_HANDLER_DESCRIPTOR_MISMATCH} 拒。
     */
    private static List<Type> captureTail(String expected, String actual) {
        List<Type> wanted = List.of(Type.getArgumentTypes(expected));
        List<Type> given = List.of(Type.getArgumentTypes(actual));
        if (given.size() <= wanted.size() || !given.subList(0, wanted.size()).equals(wanted)) {
            return List.of();
        }
        return given.subList(wanted.size(), given.size());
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
                        .put(site.site().matchIndex(), site);
            }
        }

        /** 就地换成处理器调用：静态处理器一条 {@code INVOKESTATIC}；实例处理器先把操作数搬开再压 {@code this}。 */
        private void emitReplacement(PlannedSite site) {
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
