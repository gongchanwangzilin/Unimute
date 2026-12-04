package dev.unimute.inject.injectAt;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 由 Mixin 类字节码建出的处理器表。
 *
 * <p>只读方法表：每个 Mixin 类的每个方法按 {@code name+descriptor} 建索引。读不出来的类、以及同一类里
 * 重复的方法成员，都会被记成该类的 {@code problem}，而不是悄悄从表里消失——后者会让"类读不了"冒充
 * "类里没这个处理器"，调用方看到错误的修复方向。
 */
public final class HandlerTable implements HandlerLookup {

    private static final String COERCE = "Lorg/spongepowered/asm/mixin/injection/Coerce;";

    private record ClassEntry(Map<String, HandlerMethod> methods, Optional<String> problem) {}

    private final Map<String, ClassEntry> classes;

    private HandlerTable(Map<String, ClassEntry> classes) {
        this.classes = Map.copyOf(classes);
    }

    /**
     * 从 Mixin 类字节码建表。
     *
     * @param mixinClasses 键是 Mixin 类名（点分或内部名均可），值是类字节码
     * @throws IllegalArgumentException 同一个 Mixin 类名出现两次（键规范化后冲突）
     */
    public static HandlerTable of(Map<String, byte[]> mixinClasses) {
        Objects.requireNonNull(mixinClasses, "mixinClasses");
        Map<String, ClassEntry> entries = new TreeMap<>();
        for (Map.Entry<String, byte[]> entry : mixinClasses.entrySet()) {
            String className = normalize(Objects.requireNonNull(entry.getKey(), "mixinClasses.key"));
            byte[] bytes = Objects.requireNonNull(entry.getValue(), "mixinClasses[" + className + "]");
            if (entries.put(className, read(className, bytes)) != null) {
                throw new IllegalArgumentException("同一个 Mixin 类登记了两次: " + className);
            }
        }
        return new HandlerTable(entries);
    }

    @Override
    public Optional<String> ownerProblem(String mixinClass) {
        ClassEntry entry = classes.get(normalize(mixinClass));
        if (entry == null) {
            return Optional.of("处理器表里没有 Mixin 类 " + mixinClass);
        }
        return entry.problem();
    }

    @Override
    public Optional<HandlerMethod> find(String mixinClass, String member) {
        return Optional.ofNullable(classes.get(normalize(mixinClass)))
                .flatMap(entry -> Optional.ofNullable(entry.methods().get(member)));
    }

    private static ClassEntry read(String className, byte[] bytes) {
        MethodCollector collector = new MethodCollector();
        try {
            new ClassReader(bytes).accept(collector, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        } catch (RuntimeException malformed) {
            return refuseUnreadableOwner(malformed);
        }
        return collector.toEntry(className);
    }

    private static ClassEntry refuseUnreadableOwner(RuntimeException malformed) {
        String detail = malformed.getClass().getSimpleName() + ": " + Failures.messageOf(malformed);
        return new ClassEntry(Map.of(), Optional.of("字节码无法解析（" + detail + "）"));
    }

    private static ClassEntry refuseDuplicateMember(String className, String member) {
        return new ClassEntry(
                Map.of(), Optional.of("类 " + className + " 里重复声明了方法 " + member + "（非法字节码，不挑一个用）"));
    }

    private static String normalize(String className) {
        return className.replace('/', '.');
    }

    /** 只取方法表：类名、接口标志与每个方法的名称 / 描述符 / 访问标志。 */
    private static final class MethodCollector extends ClassVisitor {

        private final Map<String, HandlerMethod> methods = new TreeMap<>();
        private String owner;
        private boolean ownerIsInterface;
        private String duplicateMember;

        private MethodCollector() {
            super(Opcodes.ASM9);
        }

        @Override
        public void visit(
                int version, int access, String name, String signature, String superName, String[] interfaces) {
            owner = name;
            ownerIsInterface = (access & Opcodes.ACC_INTERFACE) != 0;
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            String member = name + descriptor;
            // 形参注解要读完 visitEnd 才知道，所以登记推迟到 visitEnd：先写进去会丢掉 @Coerce。
            return new MethodVisitor(Opcodes.ASM9) {
                private final Set<Integer> coerced = new LinkedHashSet<>();

                /** 方法本身标了 {@code @Coerce} 时为真：处理器返回值允许声明成目标类型的父类型。 */
                private boolean returnCoerced;

                /**
                 * 方法级 {@code @Coerce} 读的是「返回值」这一位，与形参级的那一位是两件事：
                 * 上游 {@code Injector#checkCoerce(-1, …)} 走 {@code Annotations.getInvisible(method, …)}，
                 * 形参那一路才走 {@code getParameter(…)}。
                 *
                 * <p>返回 {@code null} 是 ASM 的约定——这个注解没有成员要读（弃权白名单第一类）。
                 */
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                    if (COERCE.equals(annotationDescriptor)) {
                        returnCoerced = true;
                    }
                    return null;
                }

                /**
                 * 只登记「第几个形参上有 {@code @Coerce}」，不往下读注解内容：那条内容本层用不到。
                 *
                 * <p>返回 {@code null} 是 ASM 的约定——{@code null} 表示调用方不需要回调，
                 * 不是丢数据（弃权白名单第一类）。这个形参注解本身没有成员需要读。
                 */
                @Override
                public AnnotationVisitor visitParameterAnnotation(
                        int parameter, String annotationDescriptor, boolean visible) {
                    if (COERCE.equals(annotationDescriptor)) {
                        coerced.add(parameter);
                    }
                    return null;
                }

                @Override
                public void visitEnd() {
                    if (methods.put(member, new HandlerMethod(
                            owner, name, descriptor, access, ownerIsInterface, coerced, returnCoerced)) != null) {
                        duplicateMember = member;
                    }
                }
            };
        }

        private ClassEntry toEntry(String className) {
            if (duplicateMember != null) {
                return refuseDuplicateMember(className, duplicateMember);
            }
            return new ClassEntry(Map.copyOf(methods), Optional.empty());
        }
    }
}
