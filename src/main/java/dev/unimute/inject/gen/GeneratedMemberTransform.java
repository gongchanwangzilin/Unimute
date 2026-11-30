package dev.unimute.inject.gen;

import dev.unimute.inject.InjectionKind;
import dev.unimute.inject.InjectionPlan;
import dev.unimute.inject.LedgerCodes;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * {@code @Accessor} / {@code @Invoker} 的字节码落地：把生成的读写桥/转发桥<b>真写进目标类</b>。
 *
 * <p>上游把 accessor 方法体的生成放在 {@code locate → validate → generate} 三步里，落地的三条判据在这里
 * 逐条对齐（每条都附上游出处，抄不出来的一律不写）：
 *
 * <ol>
 *   <li><b>目标成员只在目标类自己的声明里找</b>（{@code AccessorInfo.findTargetField} /
 *       {@code InvokerInfo.findTargetMethod} 都只遍历 {@code this.classNode} 的成员表）。继承来的成员
 *       在真实 Mixin 下同样找不到，所以这里也不放宽——否则同一份模组在 Fabric 上起不来、在我们这里看起来
 *       能跑，问题会拖到运行期才以别的形态炸开。</li>
 *   <li><b>定位是「名字 + 描述符」</b>：同名不同描述符不是兼容，是这个成员不存在；两种情形的拒绝码分开，
 *       因为修复动作不同（改注解里的名字 vs 改注解里的类型）。</li>
 *   <li><b>静态形状</b>：上游 {@code AccessorGenerator.checkModifiers} 只拦一种——处理器 {@code static}
 *       而目标不是 {@code static}。反方向（实例处理器读静态成员）上游允许，这里也允许。</li>
 *   <li><b>方法体的访问标志</b>：上游 {@code AccessorGenerator.createMethod} 是
 *       {@code (method.access & ~ACC_ABSTRACT) | ACC_SYNTHETIC}。本实现照抄这一条，并且把可见性
 *       <b>抬到不低于目标成员</b>：生成的桥若比它桥接的成员还窄，调用点会在运行期抛
 *       {@code IllegalAccessError}，而那个错在日志里长得像模组的错。</li>
 *   <li><b>{@code final} 字段的写</b>：上游 {@code AccessorGeneratorFieldSetter.validate} 只在处理器带
 *       {@code @Mutable} 时把目标字段的 {@code ACC_FINAL} 摘掉；不带 {@code @Mutable} 时<b>照样生成</b>，
 *       只打一条 DEBUG_VERBOSE 警告，随后运行期的 {@code PUTFIELD} 必然抛 {@code IllegalAccessError}
 *       （JVM 规范：非 {@code <init>}/{@code <clinit>} 里写 {@code final} 字段非法）。本实现与上游同形：
 *       照样生成，但把这句后果写进台账那一行（{@code site}/{@code detail}）——拒绝会误杀「声明了 setter
 *       但从不调用它」的模组，静默又会把一个运行期指向模组的崩溃藏起来，两者都不可取。
 *       {@code @Mutable} 只从处理器方法上读（上游 {@code ClassInfo.Method#isDecoratedMutable}）；处理器上的
 *       {@code @Final} 与字段的 finalness 无关，不参与这个判断。</li>
 *   <li><b>抽象目标</b>：上游 {@code AccessorGeneratorMethodProxy} 对目标方法的 {@code ACC_ABSTRACT} <b>不做任何检查</b>
 *       ——生成的桥是一次虚调用，落到运行期实现类上即可。所以「目标方法是 abstract」不是拒绝条件：
 *       接口目标（其方法按定义全是 abstract）与抽象类目标都必须能生成，接口走 {@code INVOKEINTERFACE}。</li>
 * </ol>
 *
 * <p>生成的方法不带 {@code StackMapTable}：方法体没有分支，JVM 只要求跳转目标处有帧；其余方法的既有帧
 * 由 {@code ClassWriter(COMPUTE_MAXS)} 原样保留。改写后的字节仍要过 {@code OutputBytecodeVerifier}。
 */
public final class GeneratedMemberTransform {

    /**
     * 一条生成的成员落地结果：成功带字节与落点，失败带码与理由，另一种合法结局是<b>有意跳过</b>
     * （目标类已经声明了同名同描述符的方法，接口已被满足；上游对这种成员也不再加一份）。
     */
    public record Result(byte[] bytes, String site, String code, String detail, boolean skipped) {

        static Result applied(byte[] bytes, String site, String detail) {
            return new Result(bytes, site, "", detail, false);
        }

        static Result refused(String code, String detail) {
            return new Result(null, "", code, detail, false);
        }

        static Result skipped(String detail) {
            return new Result(null, "", "", detail, true);
        }

        public boolean applied() {
            return bytes != null;
        }
    }

    private static final String MUTABLE = "Lorg/spongepowered/asm/mixin/Mutable;";

    /** 拒绝理由里最多贴几个同形状候选：够读的人看出「是名字这一维」，又不至于把台账撑爆。 */
    private static final int MAX_SHAPE_CANDIDATES = 8;
    private static final String CONSTRUCTOR = "<init>";

    private GeneratedMemberTransform() {}

    /**
     * 把一条 {@code @Accessor}/{@code @Invoker} 计划写进目标类字节。
     *
     * @param host       目标类（计划归位之后真正承载改写的那一份字节）
     * @param plan       计划；{@code targetMethod}/{@code targetDescriptor} 是目标字段或目标方法
     * @param mixinBytes 声明这条注解的 Mixin 类字节，用于读处理器方法的访问标志与 {@code @Mutable}
     */
    public static Result apply(
            byte[] host, InjectionPlan plan, byte[] mixinBytes, java.util.Map<String, String> generated) {
        if (mixinBytes == null) {
            return Result.refused(LedgerCodes.HANDLER_OWNER_UNAVAILABLE,
                    "处理器表里没有 Mixin 类 " + plan.sourceRef().mixinClass() + " 的字节码，"
                            + "无法核对 " + plan.handler() + " 的访问标志与 @Mutable");
        }
        Optional<Handler> handler = handlerOf(mixinBytes, plan.handler());
        if (handler.isEmpty()) {
            return Result.refused(LedgerCodes.HANDLER_ABSENT,
                    "Mixin 类 " + plan.sourceRef().mixinClass() + " 里找不到方法 " + plan.handler()
                            + "，无从读取它的访问标志");
        }
        Facts facts = factsOf(host);
        return plan.kind() == InjectionKind.ACCESSOR
                ? accessor(facts, plan, handler.get(), generated)
                : invoker(facts, plan, handler.get(), generated);
    }

    /**
     * 已经由本层生成过同一个桥方法了吗。
     *
     * <p>同一个方法签名只能有一份字节：两条声明要同一个目标时是重复（跳过即可），要不同目标时是冲突
     * （显式拒绝，不静默让先到者赢）。
     */
    private static Optional<Result> alreadyGenerated(
            java.util.Map<String, String> generated, InjectionPlan plan) {
        return Optional.ofNullable(generated.get(plan.handler())).map(previous -> previous.equals(plan.targetSelector())
                ? Result.skipped("同一个桥方法 " + plan.handler() + " 已由另一条声明生成，目标同为 "
                        + previous + "；不重复写入")
                : Result.refused(LedgerCodes.GENERATED_MEMBER_EXISTS,
                        "桥方法 " + plan.handler() + " 已经为 " + previous + " 生成过，这一条又要它指向 "
                                + plan.targetSelector() + "；同一签名只能有一份字节，不静默让先到者赢"));
    }

    private static Result accessor(
            Facts facts, InjectionPlan plan, Handler handler, java.util.Map<String, String> generated) {
        Type handlerType = Type.getMethodType(handler.descriptor());
        boolean getter = handlerType.getReturnType().getSort() != Type.VOID;
        Optional<Member> foundField = find(facts.fields(), plan.targetMethod(), plan.targetDescriptor());
        if (foundField.isEmpty()) {
            Optional<Member> sameName = sameNamed(facts.fields(), plan.targetMethod());
            return sameName.isPresent()
                    ? Result.refused(LedgerCodes.ACCESSOR_FIELD_DESCRIPTOR_MISMATCH,
                            absentFieldDetail(facts, plan, sameName.get()))
                    : Result.refused(LedgerCodes.ACCESSOR_FIELD_ABSENT, absentFieldDetail(facts, plan, null));
        }
        Member field = foundField.get();
        if (handler.isStatic() && !field.isStatic()) {
            return Result.refused(LedgerCodes.ACCESSOR_STATIC_MISMATCH,
                    "处理器 " + plan.handler() + " 是 static，而字段 " + field.describe()
                            + " 是实例字段；上游对「static 访问器读实例字段」是硬失败（没有接收者）");
        }
        Optional<Result> duplicate = alreadyGenerated(generated, plan);
        if (duplicate.isPresent()) {
            return duplicate.get();
        }
        boolean stripFinal = !getter && field.isFinal() && handler.mutable();
        Optional<Result> exists = alreadyDeclared(facts, plan);
        if (exists.isPresent()) {
            return exists.get();
        }
        int access = generatedAccess(facts, handler, field);
        String owner = facts.internalName();
        byte[] bytes = write(facts.bytes(), stripFinal ? field : null, (visitor) -> {
            MethodVisitor method = visitor.visitMethod(access, handler.name(), handler.descriptor(), null, null);
            method.visitCode();
            if (!field.isStatic()) {
                method.visitVarInsn(Opcodes.ALOAD, 0);
            }
            if (getter) {
                method.visitFieldInsn(field.isStatic() ? Opcodes.GETSTATIC : Opcodes.GETFIELD,
                        owner, field.name(), field.descriptor());
                method.visitInsn(handlerType.getReturnType().getOpcode(Opcodes.IRETURN));
            } else {
                Type argument = handlerType.getArgumentTypes()[0];
                method.visitVarInsn(argument.getOpcode(Opcodes.ILOAD), handler.isStatic() ? 0 : 1);
                method.visitFieldInsn(field.isStatic() ? Opcodes.PUTSTATIC : Opcodes.PUTFIELD,
                        owner, field.name(), field.descriptor());
                method.visitInsn(Opcodes.RETURN);
            }
            method.visitMaxs(0, 0);
            method.visitEnd();
        });
        generated.put(plan.handler(), plan.targetSelector());
        String site = handler.name() + handler.descriptor() + " -> "
                + (getter ? "GET" : "PUT") + (field.isStatic() ? "STATIC " : "FIELD ") + field.describe()
                + (stripFinal ? "（@Mutable：ACC_FINAL 已摘）" : "");
        String finalNote = !getter && field.isFinal() && !stripFinal
                ? "；注意：目标字段是 final 且处理器没有 @Mutable——上游同样生成这条写入（只打一条警告），"
                        + "我们照做，因此这条写入一旦被调用就会抛 IllegalAccessError；"
                        + "要让它真正生效，在处理器上加 @Mutable（上游会据此摘掉目标字段的 ACC_FINAL）"
                : "";
        return Result.applied(bytes, site,
                "生成桥方法 " + handler.name() + handler.descriptor() + " 读写字段 " + field.describe()
                        + (field.isStatic() ? "（静态）" : "（实例）") + finalNote);
    }

    private static Result invoker(
            Facts facts, InjectionPlan plan, Handler handler, java.util.Map<String, String> generated) {
        boolean factory = CONSTRUCTOR.equals(plan.targetMethod());
        Optional<Member> foundMethod = find(facts.methods(), plan.targetMethod(), plan.targetDescriptor());
        if (foundMethod.isEmpty()) {
            Optional<Member> sameName = sameNamed(facts.methods(), plan.targetMethod());
            return sameName.isPresent()
                    ? Result.refused(LedgerCodes.INVOKER_METHOD_DESCRIPTOR_MISMATCH,
                            absentMethodDetail(facts, plan, factory, sameName.get()))
                    : Result.refused(LedgerCodes.INVOKER_METHOD_ABSENT,
                            absentMethodDetail(facts, plan, factory, null));
        }
        Member method = foundMethod.get();
        if (factory) {
            String expected = "L" + facts.internalName() + ";";
            if (!handler.isStatic()) {
                return Result.refused(LedgerCodes.INVOKER_FACTORY_SHAPE_UNSUPPORTED,
                        "@Invoker 指向 " + facts.internalName().replace('/', '.') + " 的构造器，"
                                + "而处理器 " + plan.handler() + " 不是 static；上游对对象工厂要求 static");
            }
            if (!expected.equals(Type.getMethodType(handler.descriptor()).getReturnType().getDescriptor())) {
                return Result.refused(LedgerCodes.INVOKER_FACTORY_SHAPE_UNSUPPORTED,
                        "@Invoker 指向构造器，但处理器返回 "
                                + Type.getMethodType(handler.descriptor()).getReturnType().getDescriptor()
                                + "，不是目标类类型 " + expected);
            }
        } else {
            if (handler.isStatic() && !method.isStatic()) {
                return Result.refused(LedgerCodes.INVOKER_STATIC_MISMATCH,
                        "处理器 " + plan.handler() + " 是 static，而目标方法 " + method.describe()
                                + " 是实例方法；上游对「static 转发实例方法」是硬失败（没有接收者）");
            }
        }
        Optional<Result> duplicate = alreadyGenerated(generated, plan);
        if (duplicate.isPresent()) {
            return duplicate.get();
        }
        Optional<Result> exists = alreadyDeclared(facts, plan);
        if (exists.isPresent()) {
            return exists.get();
        }
        int access = generatedAccess(facts, handler, method);
        String owner = facts.internalName();
        Type[] arguments = Type.getArgumentTypes(handler.descriptor());
        Type returned = Type.getReturnType(handler.descriptor());
        byte[] bytes = write(facts.bytes(), null, (visitor) -> {
            MethodVisitor bridge = visitor.visitMethod(access, handler.name(), handler.descriptor(), null, null);
            bridge.visitCode();
            int firstLocal = handler.isStatic() ? 0 : 1;
            if (factory) {
                bridge.visitTypeInsn(Opcodes.NEW, owner);
                bridge.visitInsn(Opcodes.DUP);
                loadArguments(bridge, arguments, firstLocal);
                bridge.visitMethodInsn(Opcodes.INVOKESPECIAL, owner, CONSTRUCTOR, plan.targetDescriptor(),
                        facts.isInterface());
                bridge.visitInsn(Opcodes.ARETURN);
            } else {
                if (!method.isStatic()) {
                    bridge.visitVarInsn(Opcodes.ALOAD, 0);
                }
                loadArguments(bridge, arguments, firstLocal);
                int opcode;
                if (method.isStatic()) {
                    opcode = Opcodes.INVOKESTATIC;
                } else if (method.isPrivate()) {
                    opcode = Opcodes.INVOKESPECIAL;
                } else if (facts.isInterface()) {
                    opcode = Opcodes.INVOKEINTERFACE;
                } else {
                    opcode = Opcodes.INVOKEVIRTUAL;
                }
                bridge.visitMethodInsn(opcode, owner, method.name(), method.descriptor(),
                        facts.isInterface());
                bridge.visitInsn(returned.getOpcode(Opcodes.IRETURN));
            }
            bridge.visitMaxs(0, 0);
            bridge.visitEnd();
        });
        generated.put(plan.handler(), plan.targetSelector());
        String verb = factory ? "NEW " : "INVOKE ";
        String site = handler.name() + handler.descriptor() + " -> " + verb + method.describe();
        return Result.applied(bytes, site, factory
                ? "生成对象工厂 " + handler.name() + handler.descriptor() + " -> new " + method.describe()
                : "生成转发桥 " + handler.name() + handler.descriptor() + " -> 调用 " + method.describe());
    }

    private static void loadArguments(MethodVisitor method, Type[] arguments, int firstLocal) {
        int slot = firstLocal;
        for (Type argument : arguments) {
            method.visitVarInsn(argument.getOpcode(Opcodes.ILOAD), slot);
            slot += argument.getSize();
        }
    }

    /**
     * 目标类里已经有了同名同描述符的方法：<b>不再加一份</b>，记一条有意跳过。
     *
     * <p>这不是宽容，是上游的形态：accessor 的定位发生在所有 Mixin 合入之后（{@code AccessorInfo.locate}
     * 的注释原话是 "done after all other mixins are applied so that mixin-added fields and methods can be
     * targetted"），所以「另一个 Mixin 已经把这个方法合入目标类」与「目标类自己本来就有」都表现为成员已在。
     * 桥方法要做的就是让接口调用落到这个成员上，成员已经在，接口就已经被满足；再加一份同签名字节只会
     * 让类文件里出现两个同名同描述符的方法。
     */
    private static Optional<Result> alreadyDeclared(Facts facts, InjectionPlan plan) {
        String handler = plan.handler();
        int paren = handler.indexOf('(');
        return find(facts.methods(), handler.substring(0, paren), handler.substring(paren))
                .map(existing -> Result.skipped(
                        "目标类 " + facts.internalName().replace('/', '.') + " 已经声明了 " + existing.describe()
                                + "，与要生成的桥方法同名同描述符；接口已被既有成员满足，不再加一份"));
    }

    /**
     * 生成方法的访问标志：上游 {@code createMethod} 的 {@code (handler.access & ~ACC_ABSTRACT) | ACC_SYNTHETIC}，
     * 再把可见性抬到不低于被桥接的成员（见类注释第 4 条）。目标是接口时，带方法体的方法必须是
     * {@code public} 或 {@code private}——Java 8 之后接口方法有体就是 default 方法，{@code protected} 不合法。
     */
    private static int generatedAccess(Facts facts, Handler handler, Member target) {
        int access = (handler.access() & ~Opcodes.ACC_ABSTRACT) | Opcodes.ACC_SYNTHETIC;
        if (target.isPublic()) {
            access = (access | Opcodes.ACC_PUBLIC) & ~(Opcodes.ACC_PROTECTED | Opcodes.ACC_PRIVATE);
        } else if (target.isProtected() && (access & Opcodes.ACC_PUBLIC) == 0) {
            access = (access | Opcodes.ACC_PROTECTED) & ~Opcodes.ACC_PRIVATE;
        }
        if (facts.isInterface()) {
            access = (access & ~Opcodes.ACC_PROTECTED) | Opcodes.ACC_PUBLIC;
        }
        return access;
    }

    private static Optional<Member> sameNamed(List<Member> members, String name) {
        return members.stream().filter(member -> member.name().equals(name)).findFirst();
    }

    /** 字段找不到时把「名字在、描述符不同」与「名字都不在」分开；后者列出同描述符的字段名。 */
    private static String absentFieldDetail(Facts facts, InjectionPlan plan, Member sameNameMember) {
        Optional<Member> sameName = Optional.ofNullable(sameNameMember);
        if (sameName.isPresent()) {
            return "目标类 " + facts.internalName().replace('/', '.') + " 的字段 " + plan.targetMethod()
                    + " 声明为 " + sameName.get().descriptor() + "，而访问器按方法形状要的是 "
                    + plan.targetDescriptor() + "；定位口径是名字 + 描述符，同名不同描述符不算匹配";
        }
        return "目标类 " + facts.internalName().replace('/', '.') + " 自己没有声明字段 "
                + plan.targetMethod() + ":" + plan.targetDescriptor()
                + "（上游只在目标类自身的成员表里找字段，继承来的字段同样找不到）"
                + sameShapeHint(facts.fields(), plan.targetDescriptor(), "字段");
    }

    /**
     * 同描述符、不同名字的候选：<b>用来区分「字段真的没有」与「名字这一维没投影过来」</b>。
     *
     * <p>真实教训：mojmap 名（{@code renderables}）打到 intermediary 宿主（{@code field_22786}）上时，
     * 名字投影一断就表现为「这个字段不存在」，读的人只会去改模组。把同形状的候选名贴出来之后，
     * 一眼就能看出该查映射表而不是查模组——这也正是上游 {@code AccessorInfo.locate} 之后我们多给的一格证据。
     */
    private static String sameShapeHint(List<Member> members, String descriptor, String what) {
        List<String> candidates = new ArrayList<>();
        for (Member member : members) {
            if (member.descriptor().equals(descriptor)) {
                candidates.add(member.name());
            }
        }
        if (candidates.isEmpty()) {
            return "；该类的" + what + "表里也没有描述符为 " + descriptor + " 的成员——形状本身就对不上，"
                    + "先查注解里写的类型";
        }
        int shown = Math.min(candidates.size(), MAX_SHAPE_CANDIDATES);
        String listing = String.join(", ", candidates.subList(0, shown));
        return "；但该类的" + what + "表里有 " + candidates.size() + " 个描述符为 " + descriptor
                + " 的成员（" + listing + (shown < candidates.size() ? ", …" : "") + "），"
                + "名字不同时先查成员名投影/映射表，不要直接判成「模组写错了」";
    }

    private static String absentMethodDetail(
            Facts facts, InjectionPlan plan, boolean factory, Member sameNameMember) {
        Optional<Member> sameName = Optional.ofNullable(sameNameMember);
        String what = factory ? "构造器 " : "方法 ";
        if (sameName.isPresent()) {
            return "目标类 " + facts.internalName().replace('/', '.') + " 的" + what + plan.targetMethod()
                    + " 声明为 " + sameName.get().descriptor() + "，而 @Invoker 要的是 "
                    + plan.targetDescriptor() + "；转发要求描述符逐字一致";
        }
        return "目标类 " + facts.internalName().replace('/', '.') + " 自己没有声明" + what
                + plan.targetMethod() + plan.targetDescriptor()
                + "（上游只在目标类自身的成员表里找目标，继承来的成员同样找不到）"
                + sameShapeHint(facts.methods(), plan.targetDescriptor(), "方法");
    }

    /** 一个成员的声明事实：名字、描述符、访问标志。 */
    private record Member(String name, String descriptor, int access) {

        boolean isStatic() {
            return (access & Opcodes.ACC_STATIC) != 0;
        }

        boolean isPublic() {
            return (access & Opcodes.ACC_PUBLIC) != 0;
        }

        boolean isProtected() {
            return (access & Opcodes.ACC_PROTECTED) != 0;
        }

        boolean isPrivate() {
            return (access & Opcodes.ACC_PRIVATE) != 0;
        }

        boolean isFinal() {
            return (access & Opcodes.ACC_FINAL) != 0;
        }

        String describe() {
            return name + descriptor;
        }
    }

    /** 目标类自身的结构事实（目标类自己的成员表，不含继承）。 */
    private record Facts(byte[] bytes, String internalName, boolean isInterface, List<Member> fields,
            List<Member> methods) {}

    private static Facts factsOf(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        List<Member> fields = new ArrayList<>();
        List<Member> methods = new ArrayList<>();
        String[] name = new String[1];
        boolean[] isInterface = new boolean[1];
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visit(int version, int access, String internalName, String signature, String superName,
                    String[] interfaces) {
                name[0] = internalName;
                isInterface[0] = (access & Opcodes.ACC_INTERFACE) != 0;
            }

            @Override
            public FieldVisitor visitField(
                    int access, String fieldName, String descriptor, String signature, Object value) {
                fields.add(new Member(fieldName, descriptor, access));
                return null;
            }

            @Override
            public MethodVisitor visitMethod(
                    int access, String methodName, String descriptor, String signature, String[] exceptions) {
                methods.add(new Member(methodName, descriptor, access));
                return null;
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return new Facts(bytes, name[0], isInterface[0], List.copyOf(fields), List.copyOf(methods));
    }

    /** 处理器方法在 Mixin 字节码里的事实：名字、描述符、访问标志，以及有没有 {@code @Mutable}。 */
    private record Handler(String name, String descriptor, int access, boolean mutable) {

        boolean isStatic() {
            return (access & Opcodes.ACC_STATIC) != 0;
        }
    }

    private static Optional<Handler> handlerOf(byte[] mixinBytes, String handler) {
        int paren = handler.indexOf('(');
        String name = handler.substring(0, paren);
        String descriptor = handler.substring(paren);
        List<Handler> found = new ArrayList<>();
        new ClassReader(mixinBytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(
                    int access, String methodName, String methodDescriptor, String signature, String[] exceptions) {
                if (!name.equals(methodName) || !descriptor.equals(methodDescriptor)) {
                    return null;
                }
                boolean[] mutable = new boolean[1];
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                        if (MUTABLE.equals(annotationDescriptor)) {
                            mutable[0] = true;
                        }
                        return null;
                    }

                    @Override
                    public void visitEnd() {
                        found.add(new Handler(methodName, methodDescriptor, access, mutable[0]));
                    }
                };
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return found.stream().findFirst();
    }

    /**
     * 按「名字 + 描述符」全等查成员。
     *
     * <p>返回 {@code Optional} 而不是 {@code null}：这里「查不到」是常态（新成员还没被写过），
     * 用 null 表达就要求每个调用点写一条空分支，而空分支正是静默降级长出来的地方。
     */
    private static Optional<Member> find(List<Member> members, String name, String descriptor) {
        for (Member member : members) {
            if (member.name().equals(name) && member.descriptor().equals(descriptor)) {
                return Optional.of(member);
            }
        }
        return Optional.empty();
    }

    /** 往类里写一条方法的回调；{@code stripFinal} 非空时把那个字段的 {@code ACC_FINAL} 摘掉。 */
    private interface MethodEmitter {
        void emit(ClassVisitor visitor);
    }

    private static byte[] write(byte[] bytes, Member stripFinal, MethodEmitter emitter) {
        ClassReader reader = new ClassReader(bytes);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        ClassVisitor visitor = new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public FieldVisitor visitField(
                    int access, String name, String descriptor, String signature, Object value) {
                int adjusted = stripFinal != null && stripFinal.name().equals(name)
                        && stripFinal.descriptor().equals(descriptor)
                        ? access & ~Opcodes.ACC_FINAL
                        : access;
                return super.visitField(adjusted, name, descriptor, signature, value);
            }

            @Override
            public void visitEnd() {
                emitter.emit(this);
                super.visitEnd();
            }
        };
        reader.accept(visitor, 0);
        return writer.toByteArray();
    }
}
