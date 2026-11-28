package dev.unimute.inject.arg;

import java.util.ArrayList;
import java.util.List;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 从字节码读出 Mixin 类的结构事实：类名、{@code @Mixin} 的目标类、每个方法的注解原样元素。
 *
 * <p>只做事实收集，不做判定：哪个注解属于本模块、哪个元素被解释，都是解析器的事。
 * 三条事实纪律：
 *
 * <ol>
 *   <li><b>类名取自字节码</b>，不取自调用方，计划里的溯源自此与真实 class 文件一致；</li>
 *   <li><b>只读注解，不读代码</b>（{@code SKIP_CODE | SKIP_DEBUG | SKIP_FRAMES}）；</li>
 *   <li><b>不认识的注解不丢</b>：方法级注解全部进结果，由解析器只挑本模块认识的三个描述符，
 *       其余归别的模块，不在本模块里冒充"未映射"。</li>
 * </ol>
 */
final class AnnotationScan {

    private static final String MIXIN_DESCRIPTOR = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final int FLAGS = ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES;

    /** 一个注解：出现位置、注解描述符与元素原值。 */
    record Annotated(String location, String descriptor, AnnotationValues values) {}

    /** 一个方法：名字、描述符与它的方法级注解。 */
    record AnnotatedMethod(String name, String descriptor, List<Annotated> annotations) {
        AnnotatedMethod {
            annotations = List.copyOf(annotations);
        }

        String member() {
            return name + descriptor;
        }
    }

    /** 一个类的读取结果。{@code targets} 已规范成点分名并升序去重。 */
    record Scan(String className, boolean hasMixin, List<String> targets, List<AnnotatedMethod> methods) {
        Scan {
            targets = List.copyOf(targets);
            methods = List.copyOf(methods);
        }
    }

    private AnnotationScan() {}

    static Scan scan(byte[] classBytes) {
        Collector collector = new Collector();
        new ClassReader(classBytes).accept(collector, FLAGS);
        return collector.finish();
    }

    private static final class Collector extends ClassVisitor {

        private String className;
        private boolean hasMixin;
        private final List<String> rawTargets = new ArrayList<>();
        private final List<CollectedMethod> methods = new ArrayList<>();

        Collector() {
            super(Opcodes.ASM9);
        }

        @Override
        public void visit(
                int version, int access, String name, String signature, String superName, String[] interfaces) {
            className = name.replace('/', '.');
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            if (!MIXIN_DESCRIPTOR.equals(descriptor)) {
                return null;
            }
            hasMixin = true;
            return AnnotationValues.visitor(elements -> {
                rawTargets.addAll(elements.texts("value"));
                rawTargets.addAll(elements.texts("targets"));
            });
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            String location = className + "#" + name + descriptor;
            CollectedMethod method = new CollectedMethod(name, descriptor);
            methods.add(method);
            return new MethodVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                    return AnnotationValues.visitor(elements ->
                            method.annotations.add(new Annotated(location, annotationDescriptor, elements)));
                }
            };
        }

        Scan finish() {
            List<String> targets = rawTargets.stream()
                    .map(AnnotationScan::binaryName)
                    .distinct()
                    .sorted()
                    .toList();
            List<AnnotatedMethod> collected = methods.stream().map(CollectedMethod::result).toList();
            return new Scan(className, hasMixin, targets, collected);
        }
    }

    /**
     * 方法级注解的收集槽：注解在 {@code visitEnd} 时才落进来，所以列表必须活到 finish。
     * {@link Collector#visitMethod} 返回的是同一个对象的视图，避免"记录了一个空列表"的错位。
     */
    private static final class CollectedMethod {

        private final String name;
        private final String descriptor;
        private final List<Annotated> annotations = new ArrayList<>();

        CollectedMethod(String name, String descriptor) {
            this.name = name;
            this.descriptor = descriptor;
        }

        AnnotatedMethod result() {
            return new AnnotatedMethod(name, descriptor, annotations);
        }
    }

    /** 类字面量在注解里是 {@code Lnet/minecraft/client/MinecraftClient;}，{@code targets} 是点分名。 */
    private static String binaryName(String declared) {
        if (declared.startsWith("L") && declared.endsWith(";")) {
            return declared.substring(1, declared.length() - 1).replace('/', '.');
        }
        return declared;
    }
}
