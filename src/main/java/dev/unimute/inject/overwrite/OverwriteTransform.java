package dev.unimute.inject.overwrite;

import dev.unimute.inject.InjectionKind;
import dev.unimute.inject.InjectionPlan;
import dev.unimute.inject.injectAt.FrameHierarchy;
import dev.unimute.inject.injectAt.MethodRecipe;
import dev.unimute.inject.injectAt.TransformRejection;
import dev.unimute.inject.injectAt.TransformRejectionCode;
import dev.unimute.inject.injectAt.TransformResult;
import dev.unimute.inject.injectAt.TransformSite;
import dev.unimute.inject.AtKind;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * {@code @Overwrite} 的字节码落地：用 Mixin 侧同名同描述符的方法体整体替换目标方法体，
 * 并把目标方法原来的方法体转存成一个私有合成方法 {@code <name>$unimute$original}。
 *
 * <p>三件事按这个顺序做，缺一条都会产出坏字节码：
 *
 * <ol>
 *   <li><b>核对签名</b>：{@code @Overwrite} 要求处理器与目标同名同描述符，且 static 性一致。不一致直接拒——
 *       替换体里的 {@code this} 语义会整体错位。</li>
 *   <li><b>核对方法体里的引用</b>：处理器体是 Mixin 类的代码，换到宿主后它引用的 owner 要跟着换。
 *       引用了 Mixin 自己（{@code @Shadow} 成员、私有助手）时，宿主里必须真有那个成员才改 owner，
 *       否则拒 {@code OVERWRITE_SHADOW_MEMBER_ABSENT}；{@code super.foo()} 要换成宿主父类的同名成员，
 *       那需要成员级映射，本层没有，所以带码拒 {@code OVERWRITE_SUPER_CALL_UNSUPPORTED}。</li>
 *   <li><b>重算帧</b>：旧帧里的 {@code this} 类型属于 Mixin 类，整块换体后逐条失效，所以配方不带帧，
 *       由 {@link FrameHierarchy} 重算。</li>
 * </ol>
 *
 * <p>原方法是"转存"而不是丢弃：上游语义里模组可能通过它取原值，玩家排错时也靠它对照。
 */
public final class OverwriteTransform {

    /** 转存方法的名字后缀：确定性、可 grep，且不会与常见命名撞车。 */
    static final String ORIGINAL_SUFFIX = "$unimute$original";

    private OverwriteTransform() {}

    /**
     * 把一条 {@code @Overwrite} 计划写进宿主字节码。
     *
     * @param hostBytes   宿主类字节码
     * @param plan        注入计划；必须是 {@code OVERWRITE}
     * @param mixinBytes  Mixin 类字节码：处理器的方法体只能从这里取
     * @param classTable  宿主类表，用于重算帧时的类型层级
     */
    public static TransformResult apply(
            byte[] hostBytes, InjectionPlan plan, byte[] mixinBytes, Map<String, byte[]> classTable) {
        Objects.requireNonNull(hostBytes, "hostBytes");
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(mixinBytes, "mixinBytes");
        Objects.requireNonNull(classTable, "classTable");
        if (plan.kind() != InjectionKind.OVERWRITE) {
            return rejected(plan, TransformRejectionCode.KIND_UNSUPPORTED,
                    "@Overwrite 变换只承担 OVERWRITE 计划，收到 " + plan.kind());
        }
        HostFacts host;
        MixinFacts mixin;
        try {
            host = HostFacts.of(hostBytes, plan);
        } catch (IllegalArgumentException malformed) {
            return new TransformResult.Rejected(List.of(refuse(
                    plan, TransformRejectionCode.HOST_UNREADABLE,
                    "class 字节码无法解析: " + malformed.getMessage())));
        }
        if (host.target().isEmpty()) {
            return rejected(plan, TransformRejectionCode.TARGET_METHOD_ABSENT_IN_CLASS,
                    "宿主类 " + plan.targetClass() + " 的字节码里没有声明 " + plan.targetSelector());
        }
        try {
            mixin = MixinFacts.of(mixinBytes, plan);
        } catch (IllegalArgumentException malformed) {
            return new TransformResult.Rejected(List.of(refuse(
                    plan, TransformRejectionCode.HANDLER_OWNER_UNAVAILABLE,
                    "Mixin 类 " + plan.sourceRef().mixinClass() + " 的字节码无法解析: " + malformed.getMessage())));
        }
        if (mixin.handler().isEmpty()) {
            return rejected(plan, TransformRejectionCode.HANDLER_ABSENT,
                    "Mixin 类 " + plan.sourceRef().mixinClass() + " 里没有 @Overwrite 处理器 " + plan.handler());
        }
        TargetFacts target = host.target().get();
        MethodRecipe body = mixin.handler().get().body();
        if (!target.descriptor().equals(plan.targetDescriptor())
                || !mixin.handler().get().descriptor().equals(plan.targetDescriptor())) {
            return rejected(plan, TransformRejectionCode.OVERWRITE_HANDLER_SIGNATURE_MISMATCH,
                    "@Overwrite 要求处理器与目标同名同描述符：目标 " + plan.targetSelector() + "，处理器 "
                            + plan.handler());
        }
        if (target.isStatic() != mixin.handler().get().isStatic()) {
            return rejected(plan, TransformRejectionCode.OVERWRITE_HANDLER_SIGNATURE_MISMATCH,
                    "@Overwrite 处理器 " + plan.handler() + " 与目标 " + plan.targetSelector()
                            + " 的 static 性不一致：替换后 this 的语义会整体错位");
        }
        Optional<TransformRejection> unsupported =
                checkReferences(plan, body, mixin.className(), host);
        if (unsupported.isPresent()) {
            return new TransformResult.Rejected(List.of(unsupported.get()));
        }
        FrameHierarchy hierarchy = new FrameHierarchy(classTable);
        ClassWriter writer = hierarchy.writer();
        new ClassReader(hostBytes).accept(
                new OverwritingClassVisitor(writer, plan, target, body, mixin.className(), host.className()), 0);
        // 算不出层级是返回值不是异常：那种情况下这一份字节码必须丢掉，不猜父类。
        String frameFailure = hierarchy.frameFailure().orElse("");
        if (!frameFailure.isEmpty()) {
            return new TransformResult.Rejected(List.of(refuse(
                    plan, TransformRejectionCode.FRAME_HIERARCHY_UNRESOLVED,
                    "整块替换方法体要重算栈帧，但" + frameFailure + "；不猜父类，宁可拒绝")));
        }
        TransformSite site = new TransformSite(
                InjectionKind.OVERWRITE, AtKind.HEAD, plan.targetClass(), plan.targetSelector(), Optional.empty(),
                0, target.hasBody()
                        ? "整类方法体替换，原体转存为 " + ORIGINAL_SUFFIX
                        : "整类方法体替换（目标原本是抽象/原生方法，没有方法体可转存）");
        return new TransformResult.Transformed(writer.toByteArray(), List.of(site));
    }

    /**
     * 逐条核对处理器体里的引用：owner 指向 Mixin 类时，宿主里必须真有那个成员。
     *
     * <p>这一步在写字节码<b>之前</b>做，因为它决定"能不能改 owner"；放到写入期就只能在流里撞运气了。
     */
    private static Optional<TransformRejection> checkReferences(
            InjectionPlan plan, MethodRecipe body, String mixinClassName, HostFacts host) {
        for (MethodRecipe.Reference reference : body.references()) {
            if (!reference.owner().equals(mixinClassName)) {
                if (reference.kind() == MethodRecipe.Reference.Kind.METHOD
                        && reference.opcode() == Opcodes.INVOKESPECIAL
                        && reference.owner().equals(host.superName())
                        && !"<init>".equals(reference.name())) {
                    return Optional.of(refuse(plan, TransformRejectionCode.OVERWRITE_SUPER_CALL_UNSUPPORTED,
                            "处理器体调用了 super." + reference.name() + reference.descriptor()
                                    + "：换到宿主后这条调用要指向宿主父类的同名成员，而成员级映射不在本层"));
                }
                continue;
            }
            boolean present = switch (reference.kind()) {
                case FIELD -> host.fields().contains(
                        reference.name() + ":" + mergedDescriptor(reference.descriptor(), mixinClassName, host));
                case METHOD -> host.methods().contains(
                        reference.name() + mergedDescriptor(reference.descriptor(), mixinClassName, host));
                case TYPE, HANDLE -> false;
            };
            if (!present) {
                return Optional.of(refuse(plan, TransformRejectionCode.OVERWRITE_SHADOW_MEMBER_ABSENT,
                        "处理器体引用了 Mixin 自己的成员 " + reference.name() + nameSuffix(reference)
                                + "，而宿主类 " + host.className() + " 里没有它；"
                                + "@Shadow/@Unique 成员必须先被合入宿主，否则换完体这条引用会指向不存在的成员"));
            }
        }
        return Optional.empty();
    }

    /** 字段写 {@code name:desc}、方法写 {@code name+desc}：两种成员的重载写法不同，混写会让理由读不出来。 */
    private static String nameSuffix(MethodRecipe.Reference reference) {
        if (reference.descriptor().isEmpty()) {
            return "";
        }
        return reference.kind() == MethodRecipe.Reference.Kind.FIELD
                ? ":" + reference.descriptor()
                : reference.descriptor();
    }

    /**
     * 核对「宿主里有没有这个成员」用的描述符：指向 Mixin 自己的类型换成宿主类。
     *
     * <p>合入后的成员签名里混响类类型已经换成宿主类（上游 {@code transformMethod} 先
     * {@code transformDescriptor} 再改 owner），而处理器体里记下的还是原来那份。拿原来那份去宿主成员表里找，
     * 会把「已经合入、只是形参类型换成了宿主」判成「宿主没有这个成员」——那是误杀，代价比缺口贵。
     */
    private static String mergedDescriptor(String descriptor, String mixinClassName, HostFacts host) {
        if (descriptor == null || mixinClassName == null || descriptor.indexOf('L') < 0) {
            return descriptor;
        }
        return descriptor.replace("L" + mixinClassName + ";", "L" + host.className() + ";");
    }

    private static TransformResult rejected(InjectionPlan plan, TransformRejectionCode code, String reason) {
        return new TransformResult.Rejected(List.of(refuse(plan, code, reason)));
    }

    private static TransformRejection refuse(InjectionPlan plan, TransformRejectionCode code, String reason) {
        return new TransformRejection(code, plan.targetClass(), plan.targetSelector(), plan.handler(), reason);
    }

    /** 宿主类里跟 {@code @Overwrite} 有关的事实：类名、父类、成员清单、目标方法。 */
    private record HostFacts(
            String className, String superName, Set<String> fields, Set<String> methods,
            Optional<TargetFacts> target) {

        static HostFacts of(byte[] bytes, InjectionPlan plan) {
            String[] header = {null, null};
            Set<String> fields = new LinkedHashSet<>();
            Set<String> methods = new LinkedHashSet<>();
            Map<String, TargetFacts> targets = new LinkedHashMap<>();
            new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public void visit(int version, int access, String name, String signature, String superName,
                        String[] interfaces) {
                    header[0] = name;
                    header[1] = superName;
                }

                @Override
                public org.objectweb.asm.FieldVisitor visitField(
                        int access, String name, String descriptor, String signature, Object value) {
                    fields.add(name + ":" + descriptor);
                    return null;
                }

                @Override
                public MethodVisitor visitMethod(
                        int access, String name, String descriptor, String signature, String[] exceptions) {
                    methods.add(name + descriptor);
                    if (!name.equals(plan.targetMethod()) || !descriptor.equals(plan.targetDescriptor())) {
                        return null;
                    }
                    MethodRecipe body = new MethodRecipe();
                    targets.put(name, new TargetFacts(access, descriptor, body));
                    return body;
                }
            }, 0);
            if (header[0] == null) {
                throw new IllegalArgumentException("class 头读不出来");
            }
            return new HostFacts(header[0], header[1], fields, methods, Optional.ofNullable(targets.get(
                    plan.targetMethod())));
        }
    }

    /** 目标方法：访问标志、描述符、原方法体。 */
    private record TargetFacts(int access, String descriptor, MethodRecipe body) {

        boolean isStatic() {
            return (access & Opcodes.ACC_STATIC) != 0;
        }

        /**
         * 目标方法有没有方法体可转存。
         *
         * <p>抽象与 native 方法在字节码里本来就没有方法体（{@code Code} 属性缺席）。把它们「转存」成
         * {@code <name>$unimute$original} 会写出一条只有 {@code visitCode}/{@code visitEnd}、没有任何返回的
         * 合成方法——那是坏字节码，校验器报 {@code Execution can fall off the end of the code}，
         * 而这条错在运行期表现为 {@code VerifyError}，首帧还落在我们合成的名字上。
         * 上游对抽象方法的 {@code @Overwrite} 就是把抽象声明换成实现，没有原体可存。
         */
        boolean hasBody() {
            return (access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) == 0;
        }
    }

    /** Mixin 类里跟 {@code @Overwrite} 有关的事实：类名与处理器（同名同描述符）。 */
    private record MixinFacts(String className, Optional<HandlerFacts> handler) {

        /**
         * 读 Mixin 侧的处理器。
         *
         * <p>处理器是<b>Mixin 自己声明的方法</b>，所以按 {@code plan.handler()} 找，不按目标方法名找：
         * 目标名可能是覆写关系落到实现类之后的名字（{@code method_4707} → {@code a}），拿它去 Mixin 里
         * 找必然找不到，报出来却是「Mixin 没有这个处理器」——那句理由会把读者引到模组身上。
         */
        static MixinFacts of(byte[] bytes, InjectionPlan plan) {
            String handlerMember = plan.handler();
            int paren = handlerMember.indexOf('(');
            String handlerName = handlerMember.substring(0, paren);
            String handlerDescriptor = handlerMember.substring(paren);
            String[] className = {null};
            Map<String, HandlerFacts> handlers = new LinkedHashMap<>();
            new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public void visit(int version, int access, String name, String signature, String superName,
                        String[] interfaces) {
                    className[0] = name;
                }

                @Override
                public MethodVisitor visitMethod(
                        int access, String name, String descriptor, String signature, String[] exceptions) {
                    if (!name.equals(handlerName) || !descriptor.equals(handlerDescriptor)) {
                        return null;
                    }
                    MethodRecipe body = new MethodRecipe();
                    handlers.put(descriptor, new HandlerFacts(access, descriptor, body));
                    return body;
                }
            }, 0);
            if (className[0] == null) {
                throw new IllegalArgumentException("class 头读不出来");
            }
            return new MixinFacts(className[0], Optional.ofNullable(handlers.get(handlerDescriptor)));
        }
    }

    /** 处理器：访问标志、描述符、方法体。 */
    private record HandlerFacts(int access, String descriptor, MethodRecipe body) {

        boolean isStatic() {
            return (access & Opcodes.ACC_STATIC) != 0;
        }
    }

    /**
     * 写出去：目标方法保留自己的标志与注解，方法体换成处理器的；原方法体在 {@code visitEnd} 时转存。
     *
     * <p>为什么原体在 {@code visitEnd} 写：它的名字是新的，位置无所谓；而目标方法必须留在原位置，
     * 注解、参数、签名才不会被我们手抄一遍——手抄是这类变换最容易出错的地方。
     */
    private static final class OverwritingClassVisitor extends ClassVisitor {

        private final InjectionPlan plan;
        private final TargetFacts target;
        private final MethodRecipe body;
        private final String mixinClassName;
        private final String hostClassName;
        private final List<Label> replayLabels = new ArrayList<>();

        private OverwritingClassVisitor(
                ClassVisitor delegate, InjectionPlan plan, TargetFacts target, MethodRecipe body,
                String mixinClassName, String hostClassName) {
            super(Opcodes.ASM9, delegate);
            this.plan = plan;
            this.target = target;
            this.body = body;
            this.mixinClassName = mixinClassName;
            this.hostClassName = hostClassName;
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            MethodVisitor plain = super.visitMethod(access, name, descriptor, signature, exceptions);
            if (plain == null || !name.equals(plan.targetMethod()) || !descriptor.equals(plan.targetDescriptor())) {
                return plain;
            }
            // 目标方法体的帧同样属于旧体，重放时由 writer 重算，所以这里只丢代码、不丢注解。
            return new ReplacingMethodVisitor(plain, body, owner -> owner.equals(mixinClassName) ? hostClassName : owner);
        }

        @Override
        public void visitEnd() {
            if (!target.hasBody()) {
                super.visitEnd();
                return;
            }
            int backupAccess = (target.access() & ~(Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED
                    | Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE))
                    | Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC;
            MethodVisitor backup = super.visitMethod(
                    backupAccess, plan.targetMethod() + ORIGINAL_SUFFIX, target.descriptor(), null, null);
            if (backup != null) {
                backup.visitCode();
                target.body().replay(backup, owner -> owner);
                backup.visitMaxs(0, 0);
                backup.visitEnd();
            }
            super.visitEnd();
        }
    }

    /**
     * 目标方法的写入侧：注解照常透传，方法体的指令一概吞掉，改为重放处理器体。
     *
     * <p>这样目标方法的注解、参数、签名、异常表声明的名字都还是它自己的——我们只换了"跑什么"。
     */
    private static final class ReplacingMethodVisitor extends MethodVisitor {

        private final MethodRecipe body;
        private final java.util.function.Function<String, String> ownerMapper;

        private ReplacingMethodVisitor(
                MethodVisitor delegate, MethodRecipe body, java.util.function.Function<String, String> ownerMapper) {
            super(Opcodes.ASM9, delegate);
            this.body = body;
            this.ownerMapper = ownerMapper;
        }

        @Override
        public void visitCode() {
            super.visitCode();
            body.replay(mv, ownerMapper);
        }

        @Override
        public void visitInsn(int opcode) {}

        @Override
        public void visitIntInsn(int opcode, int operand) {}

        @Override
        public void visitVarInsn(int opcode, int slot) {}

        @Override
        public void visitTypeInsn(int opcode, String type) {}

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {}

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {}

        @Override
        public void visitInvokeDynamicInsn(String name, String descriptor, org.objectweb.asm.Handle bootstrap,
                Object... arguments) {}

        @Override
        public void visitJumpInsn(int opcode, Label label) {}

        @Override
        public void visitLabel(Label label) {}

        @Override
        public void visitLdcInsn(Object value) {}

        @Override
        public void visitIincInsn(int slot, int increment) {}

        @Override
        public void visitTableSwitchInsn(int min, int max, Label dflt, Label... labels) {}

        @Override
        public void visitLookupSwitchInsn(Label dflt, int[] keys, Label[] labels) {}

        @Override
        public void visitMultiANewArrayInsn(String descriptor, int numDimensions) {}

        @Override
        public void visitTryCatchBlock(Label start, Label end, Label handler, String type) {}

        @Override
        public void visitLocalVariable(
                String name, String descriptor, String signature, Label start, Label end, int index) {}

        @Override
        public void visitLineNumber(int line, Label start) {}

        @Override
        public void visitFrame(int type, int numLocal, Object[] local, int numStack, Object[] stack) {}

        @Override
        public void visitMaxs(int maxStack, int maxLocals) {
            super.visitMaxs(0, 0);
        }
    }
}
