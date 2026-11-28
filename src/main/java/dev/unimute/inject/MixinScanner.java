package dev.unimute.inject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 从字节码读出 Mixin 类的结构事实：{@code @Mixin} 的目标类、类级/字段级/方法级注解的原样元素。
 *
 * <p>本类只做事实收集，不做判定：哪个注解合法、哪个元素被解释，都是解析器的事。三条事实纪律：
 *
 * <ol>
 *   <li><b>类名取自字节码</b>，不取自调用方；计划里的溯源自此与真实 class 文件一致。</li>
 *   <li><b>只读注解，不读代码</b>（{@code SKIP_CODE | SKIP_DEBUG | SKIP_FRAMES}）：处理器方法体不影响注入计划。</li>
 *   <li><b>不认识的注解不丢</b>：类级、字段级、方法级的全部注解都进结果，由上层判成未映射，
 *       而不是在这里挑认识的留下、剩下的静默消失。</li>
 * </ol>
 */
final class MixinScanner {

    private static final String MIXIN_DESCRIPTOR = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final int FLAGS = ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES;

    /** 一个注解：出现位置、注解描述符与元素原值。 */
    record Annotated(String location, String descriptor, AnnotationElements elements) {}

    /** 一个方法处理器：名字、描述符与它的方法级注解。 */
    record Handler(String name, String descriptor, List<Annotated> annotations) {
        Handler {
            annotations = List.copyOf(annotations);
        }
    }

    /** 一个类的读取结果。{@code targetClasses} 已规范成点分名并升序去重。 */
    record Scan(
            String className,
            boolean hasMixin,
            List<String> targetClasses,
            List<Annotated> classLevel,
            List<Annotated> fieldLevel,
            List<Handler> handlers) {
        Scan {
            targetClasses = List.copyOf(targetClasses);
            classLevel = List.copyOf(classLevel);
            fieldLevel = List.copyOf(fieldLevel);
            handlers = List.copyOf(handlers);
        }
    }

    private MixinScanner() {}

    static Scan scan(byte[] classBytes) {
        Collector collector = new Collector();
        new ClassReader(classBytes).accept(collector, FLAGS);
        return collector.finish();
    }

    private static final class Collector extends ClassVisitor {

        private String className;
        private boolean hasMixin;
        private final List<String> rawTargets = new ArrayList<>();
        private final List<Annotated> classLevel = new ArrayList<>();
        private final List<Annotated> fieldLevel = new ArrayList<>();
        private final List<MethodAnnotations> methods = new ArrayList<>();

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
            if (MIXIN_DESCRIPTOR.equals(descriptor)) {
                hasMixin = true;
                return collector(elements -> {
                    rawTargets.addAll(elements.texts("value"));
                    rawTargets.addAll(elements.texts("targets"));
                });
            }
            String location = className + ".class";
            return collector(elements -> classLevel.add(new Annotated(location, descriptor, elements)));
        }

        @Override
        public FieldVisitor visitField(
                int access, String name, String descriptor, String signature, Object value) {
            String location = className + "#" + name;
            return new FieldVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                    return collector(elements -> fieldLevel.add(new Annotated(location, annotationDescriptor, elements)));
                }
            };
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            String location = className + "#" + name + descriptor;
            MethodAnnotations method = new MethodAnnotations(name, descriptor);
            methods.add(method);
            return new MethodVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                    return collector(elements ->
                            method.annotations.add(new Annotated(location, annotationDescriptor, elements)));
                }
            };
        }

        Scan finish() {
            List<Handler> handlers = new ArrayList<>();
            for (MethodAnnotations method : methods) {
                handlers.add(new Handler(method.name, method.descriptor, method.annotations));
            }
            return new Scan(
                    className,
                    hasMixin,
                    rawTargets.stream().map(MixinScanner::binaryName).distinct().sorted().toList(),
                    classLevel,
                    fieldLevel,
                    handlers);
        }
    }

    /** 方法级注解的收集槽：注解在 visitEnd 时才落进来，所以列表必须活到 finish。 */
    private static final class MethodAnnotations {

        private final String name;
        private final String descriptor;
        private final List<Annotated> annotations = new ArrayList<>();

        MethodAnnotations(String name, String descriptor) {
            this.name = name;
            this.descriptor = descriptor;
        }
    }

    /** 类字面量在注解里是 {@code Lnet/minecraft/client/MinecraftClient;}，{@code targets} 是点分名。 */
    private static String binaryName(String declared) {
        if (declared.startsWith("L") && declared.endsWith(";")) {
            return declared.substring(1, declared.length() - 1).replace('/', '.');
        }
        return declared;
    }

    /**
     * 收集一个注解的全部元素。嵌套注解与数组各自递归：数组在 {@code visitEnd} 时成为一个
     * {@link AnnotationValue.Sequence}，嵌套注解成为 {@link AnnotationValue.Nested}。
     */
    private static AnnotationVisitor collector(Consumer<AnnotationElements> sink) {
        Map<String, AnnotationValue> values = new LinkedHashMap<>();
        return new AnnotationVisitor(Opcodes.ASM9) {
            @Override
            public void visit(String name, Object value) {
                values.put(name, AnnotationValue.convert(value));
            }

            @Override
            public void visitEnum(String name, String descriptor, String value) {
                values.put(name, new AnnotationValue.Enumeration(value));
            }

            @Override
            public AnnotationVisitor visitAnnotation(String name, String descriptor) {
                return collector(nested -> values.put(name, new AnnotationValue.Nested(nested.elements())));
            }

            @Override
            public AnnotationVisitor visitArray(String name) {
                List<AnnotationValue> items = new ArrayList<>();
                return new AnnotationVisitor(Opcodes.ASM9) {
                    @Override
                    public void visit(String elementName, Object value) {
                        items.add(AnnotationValue.convert(value));
                    }

                    @Override
                    public void visitEnum(String elementName, String descriptor, String value) {
                        items.add(new AnnotationValue.Enumeration(value));
                    }

                    @Override
                    public AnnotationVisitor visitAnnotation(String elementName, String descriptor) {
                        return collector(nested -> items.add(new AnnotationValue.Nested(nested.elements())));
                    }

                    @Override
                    public void visitEnd() {
                        values.put(name, new AnnotationValue.Sequence(items));
                    }
                };
            }

            @Override
            public void visitEnd() {
                sink.accept(new AnnotationElements(values));
            }
        };
    }
}
