package dev.unimute.convert.forge;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 一个 Forge {@code @Mod} 候选类的字节码事实：类名、注解取值与全部构造器。
 *
 * <p>Forge 1.20.1 的 {@code @Mod}（{@code Lnet/minecraftforge/fml/common/Mod;}）只有 {@code value} 一个元素，
 * 没有 NeoForge 那样的 {@code dist} 数组——Forge 的侧别声明在元数据的顶层 {@code clientSideOnly}，不在注解上。
 *
 * <p>字节码读不出来（条目名以 {@code .class} 结尾却不是合法类文件）是一个具体事实，必须带原因返回，
 * 不能当成「这个类没有 @Mod」放过去：ASM 的 {@link ClassReader} 对这类输入抛
 * {@link IllegalArgumentException}，本类把它收成 {@link Read#problem()}，由转换器判成制品缺陷。
 */
final class ForgeModClass {

    static final String MOD_ANNOTATION = "Lnet/minecraftforge/fml/common/Mod;";
    static final String MOD_ANNOTATION_NAME = "net.minecraftforge.fml.common.Mod";

    /** 一个构造器的字节码事实：可见性 + 实测描述符。 */
    record ConstructorFact(String visibility, String descriptor) {

        boolean isPublic() {
            return "public".equals(visibility);
        }

        String render() {
            return visibility + " <init>" + descriptor;
        }
    }

    private final String className;
    private final String entry;
    private final String annotationValue;
    private final boolean annotated;
    private final List<ConstructorFact> constructors;

    private ForgeModClass(
            String className,
            String entry,
            String annotationValue,
            boolean annotated,
            List<ConstructorFact> constructors) {
        this.className = className;
        this.entry = entry;
        this.annotationValue = annotationValue;
        this.annotated = annotated;
        this.constructors = List.copyOf(constructors);
    }

    /** 条目名以 {@code .class} 结尾却不是可读取的类文件：转换器必须把它判成制品缺陷，不得当成「没有 @Mod」。 */
    static final class UnreadableClass extends RuntimeException {

        private static final long serialVersionUID = 1L;

        UnreadableClass(String entry, RuntimeException malformed) {
            super(
                    "条目 " + entry + " 以 .class 结尾但不是可读取的类文件（" + malformed.getClass().getSimpleName()
                            + ": " + malformed.getMessage() + "）：@Mod 入口点无法在不猜测的前提下判定",
                    malformed);
        }
    }

    static ForgeModClass read(String entry, byte[] classBytes) {
        Visitor visitor = new Visitor(entry);
        try {
            new ClassReader(classBytes).accept(visitor, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);
        } catch (IllegalArgumentException | ArrayIndexOutOfBoundsException malformed) {
            throw new UnreadableClass(entry, malformed);
        }
        return visitor.finish();
    }

    String className() {
        return className;
    }

    String entry() {
        return entry;
    }

    String annotationValue() {
        return annotationValue;
    }

    boolean annotated() {
        return annotated;
    }

    List<ConstructorFact> constructors() {
        return constructors;
    }

    /** 全部 public 构造器，按描述符排序（确定性）。 */
    List<ConstructorFact> publicConstructors() {
        return constructors.stream().filter(ConstructorFact::isPublic).toList();
    }

    String describe() {
        return className + (annotationValue == null ? " @Mod" : " @Mod(\"" + annotationValue + "\")");
    }

    private static final class Visitor extends ClassVisitor {

        private final String entry;
        private final List<ConstructorFact> constructors = new ArrayList<>();
        private String className = "";
        private String annotationValue;
        private boolean annotated;

        Visitor(String entry) {
            super(Opcodes.ASM9);
            this.entry = entry;
        }

        @Override
        public void visit(
                int version, int access, String name, String signature, String superName, String[] interfaces) {
            className = name.replace('/', '.');
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            if (!MOD_ANNOTATION.equals(descriptor)) {
                return null;
            }
            annotated = true;
            return new AnnotationVisitor(Opcodes.ASM9) {
                @Override
                public void visit(String name, Object value) {
                    if ("value".equals(name) && value instanceof String text) {
                        annotationValue = text;
                    }
                }
            };
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            if ("<init>".equals(name)) {
                constructors.add(new ConstructorFact(visibility(access), descriptor));
            }
            return null;
        }

        ForgeModClass finish() {
            List<ConstructorFact> sorted = new ArrayList<>(constructors);
            sorted.sort(Comparator.comparing(ConstructorFact::descriptor)
                    .thenComparing(ConstructorFact::visibility));
            return new ForgeModClass(className, entry, annotationValue, annotated, sorted);
        }

        private static String visibility(int access) {
            if ((access & Opcodes.ACC_PUBLIC) != 0) {
                return "public";
            }
            if ((access & Opcodes.ACC_PROTECTED) != 0) {
                return "protected";
            }
            if ((access & Opcodes.ACC_PRIVATE) != 0) {
                return "private";
            }
            return "package-private";
        }
    }
}
