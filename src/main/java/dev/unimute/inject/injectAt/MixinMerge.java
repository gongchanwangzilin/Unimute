package dev.unimute.inject.injectAt;

import dev.unimute.inject.InjectionPlan;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * Mixin 类合入宿主：把实例处理器（以及它顺手要用到的私有成员）搬进宿主类，让 {@code @Inject} 能以
 * {@code this.handler()} 的形态落地。
 *
 * <p>为什么必须合入而不是"直接调 Mixin 类的实例方法"：Mixin 语义里处理器就是目标类的成员，
 * {@code this} 是宿主实例、{@code @Shadow} 成员就是宿主成员。跨类调用要求 Mixin 类自己可加载、要求把宿主实例
 * 硬塞成参数，一旦处理器的字段引用指着 Mixin 类而不是宿主类，跑起来读到的是另一份状态。
 *
 * <p>合入的范围是<b>闭合</b>的：从要用的处理器出发，把它调用的本类方法（静态与否都算）、读写的本类字段一并搬走
 * （{@code @Shadow} 成员不搬，它们本来就属于宿主，只核对宿主里真有）。所以搬过去的方法体里不会残留指向
 * Mixin 类的成员引用，宿主也不必在运行期把 Mixin 类当工具类加载。
 *
 * <p>静态处理器同样合入：Mixin 里处理器一律是被搬进目标类的成员，所以 {@code private static} 处理器搬过去就是
 * 宿主的私有静态方法，{@code INVOKESTATIC} 天然可见——这也是真实模组里最常见的那种写法。
 *
 * <p>不猜的地方：成员名与宿主已有成员冲突且没有 {@code @Unique} 时拒绝（{@code MERGE_MEMBER_CONFLICT}）；
 * {@code @Shadow} 声明的成员宿主里没有时拒绝；方法体里出现"把 Mixin 类自己当类型用"（NEW/checkcast/字段类型是
 * 自己）时拒绝——那要么需要再造一个类，要么是模组侧写错了，两种都不该由变换器偷偷改写。
 */
public final class MixinMerge {

    private static final String MIXIN_ANNOTATION_PREFIX = "Lorg/spongepowered/asm/mixin/";
    private static final String SHADOW = MIXIN_ANNOTATION_PREFIX + "Shadow;";
    private static final String UNIQUE = MIXIN_ANNOTATION_PREFIX + "Unique;";
    private static final String MERGED_PREFIX = "unimute$";

    /** 合入结果：宿主字节码 + 处理器成员到宿主成员的对应表（键是 {@code mixinClass#member}）。 */
    public sealed interface Result permits Applied, Refused {}

    /** 合入成功。{@code handlers} 的键是 {@code Mixin 点分类名#成员}。 */
    public record Applied(byte[] hostBytes, Map<String, HandlerMethod> handlers) implements Result {

        public Applied {
            if (hostBytes == null) {
                throw new IllegalArgumentException("applied.hostBytes 不得为空");
            }
            handlers = Map.copyOf(handlers);
        }

        @Override
        public byte[] hostBytes() {
            return hostBytes.clone();
        }
    }

    /** 合入失败：整批这次合入的实例处理器一条也落不下去，理由带码。 */
    public record Refused(TransformRejectionCode code, String reason) implements Result {

        public Refused {
            if (code == null) {
                throw new IllegalArgumentException("refused.code 不得为空");
            }
            reason = reason == null ? "" : reason;
        }
    }

    private MixinMerge() {}

    /**
     * 把 {@code mixinBytes} 里 {@code plans} 用到的实例处理器合入 {@code hostBytes}。
     *
     * @param hostBytes    宿主类字节码（可能是已被前面的注入改过的版本）
     * @param hostInternal 宿主类内部名
     * @param mixinBytes   Mixin 类字节码
     * @param plans        指向这个 Mixin 类的注入计划；只有实例处理器会被合入
     */
    public static Result merge(
            byte[] hostBytes, String hostInternal, byte[] mixinBytes, List<InjectionPlan> plans) {
        MemberScan host;
        MemberScan mixin;
        try {
            host = scan(hostBytes);
        } catch (RuntimeException malformed) {
            return refuseHostUnreadable(malformed);
        }
        try {
            mixin = scan(mixinBytes);
        } catch (RuntimeException malformed) {
            return refuseMixinUnreadable(malformed);
        }
        if (!host.name.equals(hostInternal)) {
            return new Refused(TransformRejectionCode.TARGET_CLASS_MISMATCH,
                    "要合入的宿主是 " + hostInternal + "，字节码里却是 " + host.name);
        }

        Set<String> needed = new LinkedHashSet<>();
        for (InjectionPlan plan : plans) {
            needed.add(plan.handler());
        }
        Closure closure = closure(mixin, needed);
        if (closure.problem().isPresent()) {
            return new Refused(closure.problemCode().orElse(TransformRejectionCode.MERGE_SELF_TYPE_REFERENCE),
                    closure.problem().get());
        }
        if (closure.methods().isEmpty()) {
            return new Refused(TransformRejectionCode.HANDLER_ABSENT,
                    "Mixin 类 " + mixin.name + " 里没有计划用到的实例处理器 " + needed);
        }

        Map<String, String> methodNames = new TreeMap<>();
        Map<String, String> fieldNames = new TreeMap<>();
        for (String key : closure.methods()) {
            Member member = mixin.method(key);
            Optional<String> emitted = emittedName(host, mixin, member, key);
            if (emitted.isEmpty()) {
                return new Refused(TransformRejectionCode.MERGE_MEMBER_CONFLICT,
                        "Mixin 成员 " + mixin.name + "#" + key + " 与宿主 " + hostInternal
                                + " 的同名同描述符成员冲突，且没有 @Unique 允许改名");
            }
            methodNames.put(key, emitted.get());
        }
        for (String key : closure.fields()) {
            Member member = mixin.field(key);
            Optional<String> emitted = emittedName(host, mixin, member, key);
            if (emitted.isEmpty()) {
                return new Refused(TransformRejectionCode.MERGE_MEMBER_CONFLICT,
                        "Mixin 字段 " + mixin.name + "#" + key + " 与宿主 " + hostInternal
                                + " 的同名同描述符字段冲突，且没有 @Unique 允许改名");
            }
            fieldNames.put(key, emitted.get());
        }
        for (String key : closure.shadows()) {
            Member member = mixin.members().get(key);
            if (!host.members().containsKey(key)) {
                return new Refused(TransformRejectionCode.MERGE_SHADOW_MEMBER_ABSENT,
                        "@Shadow 声明的 " + key + " 在宿主 " + hostInternal + " 里不存在；合入后这条引用会指向空气");
            }
            if (member == null) {
                return new Refused(TransformRejectionCode.MERGE_SHADOW_MEMBER_ABSENT,
                        "@Shadow 声明的 " + key + " 在 Mixin 类里也找不到声明");
            }
        }

        ClassWriter writer = new ClassWriter(0);
        Remap remap = new Remap(mixin.name, hostInternal, methodNames, fieldNames, closure.shadows());
        try {
            new ClassReader(hostBytes).accept(new ClassVisitor(Opcodes.ASM9, writer) {
                @Override
                public void visitEnd() {
                    new ClassReader(mixinBytes)
                            .accept(new Copier(writer, remap, closure.methods(), closure.fields()), 0);
                    super.visitEnd();
                }
            }, 0);
        } catch (RuntimeException malformed) {
            return refuseMergeWriteFailure(malformed);
        }

        Map<String, HandlerMethod> handlers = new TreeMap<>();
        for (String key : closure.methods()) {
            Member member = mixin.method(key);
            if (!isHandler(plans, key)) {
                continue;
            }
            handlers.put(mixin.dotted() + "#" + key, new HandlerMethod(
                    hostInternal, methodNames.get(key), member.descriptor(), member.access(), false));
        }
        return new Applied(writer.toByteArray(), handlers);
    }

    private static Refused refuseHostUnreadable(RuntimeException malformed) {
        return new Refused(TransformRejectionCode.HOST_UNREADABLE,
                "宿主类字节码无法解析: " + malformed.getMessage());
    }

    private static Refused refuseMixinUnreadable(RuntimeException malformed) {
        return new Refused(TransformRejectionCode.MERGE_MIXIN_UNREADABLE,
                "Mixin 类字节码无法解析: " + malformed.getMessage());
    }

    private static Refused refuseMergeWriteFailure(RuntimeException malformed) {
        return new Refused(TransformRejectionCode.MERGE_MIXIN_UNREADABLE,
                "合入期读写字节码失败: " + malformed.getMessage());
    }

    private static boolean isHandler(List<InjectionPlan> plans, String key) {
        for (InjectionPlan plan : plans) {
            if (plan.handler().equals(key)) {
                return true;
            }
        }
        return false;
    }

    /** 要搬的成员：方法、字段、以及被引用但留在宿主的 {@code @Shadow} 成员。 */
    private record Closure(Set<String> methods, Set<String> fields, Set<String> shadows,
            Optional<TransformRejectionCode> problemCode, Optional<String> problem) {

        private Closure {
            methods = Set.copyOf(methods);
            fields = Set.copyOf(fields);
            shadows = Set.copyOf(shadows);
        }

    }

    /** 拒绝建一个空闭合：方法和字段一个都不搬，只带码与理由。 */
    private static Closure refuseClosure(TransformRejectionCode code, String reason) {
        return new Closure(Set.of(), Set.of(), Set.of(), Optional.of(code), Optional.of(reason));
    }

    /**
     * 从处理器出发做闭合：处理器调用的本类实例方法继续展开，本类字段登记（{@code @Shadow} 的单独记）。
     */
    private static Closure closure(MemberScan mixin, Set<String> needed) {
        Set<String> methods = new TreeSet<>();
        Set<String> fields = new TreeSet<>();
        Set<String> shadows = new TreeSet<>();
        Deque<String> work = new ArrayDeque<>();
        for (String member : needed) {
            Member declared = mixin.method(member);
            if (declared == null) {
                return refuseClosure(TransformRejectionCode.MERGE_MEMBER_ABSENT,
                        "计划声明的处理器 " + member + " 不是 " + mixin.name + " 里的方法成员");
            }
            work.add(member);
        }
        while (!work.isEmpty()) {
            String member = work.removeFirst();
            if (methods.contains(member)) {
                continue;
            }
            Member declared = mixin.method(member);
            if (declared == null) {
                return refuseClosure(TransformRejectionCode.MERGE_MEMBER_ABSENT,
                        "处理器链上的 " + member + " 没有被 " + mixin.name + " 声明，合入时无从搬起");
            }
            methods.add(member);
            for (Reference reference : mixin.references.getOrDefault(member, List.of())) {
                if (reference.kind() == Reference.Kind.SELF_TYPE) {
                    return refuseClosure(TransformRejectionCode.MERGE_SELF_TYPE_REFERENCE,
                            "处理器 " + member + " 把 Mixin 类自己当类型用（" + reference.detail()
                                    + "）；合入后这份类型引用没有对应物");
                }
                if (reference.kind() == Reference.Kind.METHOD) {
                    Member target = mixin.method(reference.member());
                    if (target == null) {
                        return refuseClosure(TransformRejectionCode.MERGE_MEMBER_ABSENT,
                                "成员 " + member + " 调用了 " + mixin.name + " 没声明的 "
                                        + reference.member());
                    }
                    if (target.shadow()) {
                        shadows.add(reference.member());
                    } else {
                        work.add(reference.member());
                    }
                } else {
                    Member target = mixin.field(reference.member());
                    if (target == null) {
                        return refuseClosure(TransformRejectionCode.MERGE_MEMBER_ABSENT,
                                "成员 " + member + " 读写了 " + mixin.name + " 没声明的 "
                                        + reference.member());
                    }
                    if (target.shadow()) {
                        shadows.add(reference.member());
                    } else {
                        fields.add(reference.member());
                    }
                }
            }
        }
        return new Closure(methods, fields, shadows, Optional.empty(), Optional.empty());
    }

    private static Optional<String> emittedName(MemberScan host, MemberScan mixin, Member member, String key) {
        if (!host.members().containsKey(key)) {
            return Optional.of(member.name());
        }
        if (!member.unique()) {
            return Optional.empty();
        }
        return Optional.of(MERGED_PREFIX + simpleName(mixin.name) + "$" + member.name());
    }

    private static String simpleName(String internalName) {
        int slash = internalName.lastIndexOf('/');
        return slash < 0 ? internalName : internalName.substring(slash + 1);
    }

    /** 一个类的成员与成员引用。 */
    private static final class MemberScan extends ClassVisitor {

        private String name = "";
        private final Map<String, Member> members = new TreeMap<>();
        private final Map<String, List<Reference>> references = new TreeMap<>();

        private MemberScan() {
            super(Opcodes.ASM9);
        }

        private Map<String, Member> members() {
            return members;
        }

        /** 方法成员；键不是方法形态时为空。 */
        private Member method(String key) {
            Member member = members.get(key);
            return member != null && key.indexOf('(') >= 0 ? member : null;
        }

        /** 字段成员；键不是字段形态时为空。 */
        private Member field(String key) {
            Member member = members.get(key);
            return member != null && key.indexOf(':') >= 0 ? member : null;
        }

        private String dotted() {
            return name.replace('/', '.');
        }

        @Override
        public void visit(int version, int access, String className, String signature, String superName,
                String[] interfaces) {
            name = className;
        }

        @Override
        public FieldVisitor visitField(
                int access, String fieldName, String descriptor, String signature, Object value) {
            Set<String> annotations = new LinkedHashSet<>();
            return new FieldVisitor(Opcodes.ASM9) {
                @Override
                public org.objectweb.asm.AnnotationVisitor visitAnnotation(String annotationDescriptor,
                        boolean visible) {
                    annotations.add(annotationDescriptor);
                    return null;
                }

                @Override
                public void visitEnd() {
                    members.put(fieldName + descriptor, new Member(access, fieldName, descriptor, signature,
                            annotations.contains(SHADOW), annotations.contains(UNIQUE)));
                }
            };
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String methodName, String descriptor, String signature, String[] exceptions) {
            String key = methodName + descriptor;
            List<Reference> found = new ArrayList<>();
            references.put(key, found);
            Set<String> annotations = new LinkedHashSet<>();
            return new MethodVisitor(Opcodes.ASM9) {
                @Override
                public org.objectweb.asm.AnnotationVisitor visitAnnotation(String annotationDescriptor,
                        boolean visible) {
                    annotations.add(annotationDescriptor);
                    return null;
                }

                @Override
                public void visitFieldInsn(int opcode, String owner, String fieldName, String fieldDescriptor) {
                    if (owner.equals(name)) {
                        found.add(Reference.field(fieldName + fieldDescriptor));
                    }
                }

                @Override
                public void visitMethodInsn(int opcode, String owner, String invoked, String invokedDescriptor,
                        boolean isInterface) {
                    if (owner.equals(name)) {
                        found.add(Reference.method(invoked + invokedDescriptor));
                    }
                }

                @Override
                public void visitTypeInsn(int opcode, String type) {
                    if (type.equals(name)) {
                        found.add(Reference.selfType("type instruction opcode " + opcode));
                    }
                }

                @Override
                public void visitLdcInsn(Object value) {
                    if (value instanceof Type constant && name.equals(constant.getInternalName())) {
                        found.add(Reference.selfType("class constant"));
                    }
                }

                @Override
                public void visitEnd() {
                    members.put(key, new Member(access, methodName, descriptor, signature,
                            annotations.contains(SHADOW), annotations.contains(UNIQUE)));
                }
            };
        }

        private static MemberScan of(byte[] bytes) {
            MemberScan scan = new MemberScan();
            new ClassReader(bytes).accept(scan, 0);
            return scan;
        }
    }

    private static MemberScan scan(byte[] bytes) {
        return MemberScan.of(bytes);
    }

    /** 一条成员声明。 */
    private record Member(int access, String name, String descriptor, String signature, boolean shadow,
            boolean unique) {

        private boolean staticMember() {
            return (access & Opcodes.ACC_STATIC) != 0;
        }

        private String key() {
            return name + descriptor;
        }
    }

    /** 处理器方法体里指向本类的一处引用。 */
    private record Reference(Kind kind, String member, String detail) {

        private enum Kind { METHOD, FIELD, SELF_TYPE }

        private static Reference method(String member) {
            return new Reference(Kind.METHOD, member, "");
        }

        private static Reference field(String member) {
            return new Reference(Kind.FIELD, member, "");
        }

        private static Reference selfType(String detail) {
            return new Reference(Kind.SELF_TYPE, "", detail);
        }
    }

    /** 把 Mixin 类的成员引用改写成宿主类的成员引用。 */
    private record Remap(String mixinInternal, String hostInternal, Map<String, String> methodNames,
            Map<String, String> fieldNames, Set<String> shadows) {

        private String owner(String owner) {
            return mixinInternal.equals(owner) ? hostInternal : owner;
        }

        private String methodName(String member) {
            return methodNames.getOrDefault(member, member.substring(0, member.indexOf('(')));
        }

        private String fieldName(String member) {
            return fieldNames.getOrDefault(member, member.substring(0, member.indexOf(':')));
        }

        private String descriptor(String descriptor) {
            return descriptor == null ? null : descriptor.replace("L" + mixinInternal + ";", "L" + hostInternal + ";");
        }

        private Object frameEntry(Object entry) {
            return mixinInternal.equals(entry) ? hostInternal : entry;
        }
    }

    /** 只搬指定的字段与方法，其余（类头、源码、内部类、属性）一律不搬。 */
    private static final class Copier extends ClassVisitor {

        private final Remap remap;
        private final Set<String> methods;
        private final Set<String> fields;

        private Copier(ClassVisitor out, Remap remap, Set<String> methods, Set<String> fields) {
            super(Opcodes.ASM9, out);
            this.remap = remap;
            this.methods = methods;
            this.fields = fields;
        }

        @Override
        public void visit(int version, int access, String name, String signature, String superName,
                String[] interfaces) {}

        @Override
        public void visitSource(String source, String debug) {}

        @Override
        public void visitOuterClass(String owner, String name, String descriptor) {}

        @Override
        public void visitInnerClass(String name, String outerName, String innerName, int access) {}

        @Override
        public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
            if (!fields.contains(name + descriptor)) {
                return null;
            }
            return new DroppingFieldVisitor(cv.visitField(access, remap.fieldName(name + descriptor),
                    remap.descriptor(descriptor), remap.descriptor(signature), value));
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            if (!methods.contains(name + descriptor)) {
                return null;
            }
            MethodVisitor plain = cv.visitMethod(access, remap.methodName(name + descriptor),
                    remap.descriptor(descriptor), remap.descriptor(signature), exceptions);
            return new RemappingMethodVisitor(plain, remap);
        }
    }

    /** 丢掉 Mixin 自带注解：合入的是成员本身，{@code @Inject} 之类不该跟着搬进宿主。 */
    private static final class DroppingFieldVisitor extends FieldVisitor {

        private DroppingFieldVisitor(FieldVisitor delegate) {
            super(Opcodes.ASM9, delegate);
        }

        @Override
        public org.objectweb.asm.AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            if (descriptor.startsWith(MIXIN_ANNOTATION_PREFIX)) {
                return null;
            }
            return super.visitAnnotation(descriptor, visible);
        }
    }

    /** 按 {@link Remap} 改 owner / 成员名 / 描述符 / 栈帧类型。 */
    private static final class RemappingMethodVisitor extends MethodVisitor {

        private final Remap remap;

        private RemappingMethodVisitor(MethodVisitor delegate, Remap remap) {
            super(Opcodes.ASM9, delegate);
            this.remap = remap;
        }

        @Override
        public org.objectweb.asm.AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            if (descriptor.startsWith(MIXIN_ANNOTATION_PREFIX)) {
                return null;
            }
            return super.visitAnnotation(descriptor, visible);
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            String key = name + descriptor;
            super.visitFieldInsn(opcode, remap.owner(owner),
                    remap.mixinInternal().equals(owner) ? remap.fieldName(key) : name,
                    remap.descriptor(descriptor));
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            String key = name + descriptor;
            if (remap.mixinInternal().equals(owner) && remap.methodNames().containsKey(key)) {
                super.visitMethodInsn(opcode, remap.hostInternal(), remap.methodName(key),
                        remap.descriptor(descriptor), false);
                return;
            }
            if (remap.mixinInternal().equals(owner) && remap.shadows().contains(key)) {
                super.visitMethodInsn(opcode, remap.hostInternal(), name, remap.descriptor(descriptor),
                        isInterface);
                return;
            }
            super.visitMethodInsn(opcode, owner, name, remap.descriptor(descriptor), isInterface);
        }

        @Override
        public void visitTypeInsn(int opcode, String type) {
            super.visitTypeInsn(opcode, remap.owner(type));
        }

        @Override
        public void visitLdcInsn(Object value) {
            if (value instanceof Type constant && remap.mixinInternal().equals(constant.getInternalName())) {
                super.visitLdcInsn(Type.getObjectType(remap.hostInternal()));
                return;
            }
            super.visitLdcInsn(value);
        }

        @Override
        public void visitMultiANewArrayInsn(String descriptor, int numDimensions) {
            super.visitMultiANewArrayInsn(remap.descriptor(descriptor), numDimensions);
        }

        @Override
        public void visitTryCatchBlock(Label start, Label end, Label handler, String type) {
            super.visitTryCatchBlock(start, end, handler, remap.owner(type));
        }

        @Override
        public void visitFrame(int type, int numLocal, Object[] local, int numStack, Object[] stack) {
            if (local == null) {
                super.visitFrame(type, numLocal, null, numStack, stack);
                return;
            }
            Object[] mappedLocal = new Object[numLocal];
            for (int index = 0; index < numLocal; index++) {
                mappedLocal[index] = remap.frameEntry(local[index]);
            }
            super.visitFrame(type, numLocal, mappedLocal, numStack, stack);
        }
    }

    /** 计划里声明了这个处理器、但它不是实例方法的那些键（调用方据此决定要不要合入）。 */
    public static List<String> instanceHandlers(
            HandlerLookup handlers, String mixinClass, List<InjectionPlan> plans) {
        List<String> found = new ArrayList<>();
        for (InjectionPlan plan : plans) {
            Optional<HandlerMethod> method = handlers.find(mixinClass, plan.handler());
            if (method.isPresent() && !method.get().isStatic()) {
                found.add(plan.handler());
            }
        }
        return found;
    }

    /** 一个类里被 {@code @Shadow}/{@code @Unique} 标记过的成员键，供诊断与测试使用。 */
    static Map<String, Boolean> annotationIndex(Map<String, byte[]> classes) {
        Map<String, Boolean> index = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> entry : classes.entrySet()) {
            MemberScan scan = scan(entry.getValue());
            for (Member member : scan.members().values()) {
                index.put(entry.getKey() + "#" + member.key(), member.shadow() || member.unique());
            }
        }
        return index;
    }
}
