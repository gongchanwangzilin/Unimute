package dev.unimute.convert;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 从字节码读取 Mixin 声明（v1 能力边界：只认下表中的注解，其余一律记为未映射声明）。
 *
 * <p>能力边界是显式的：任何本类不认识的类/方法/字段注解都会进入 {@code unmappable}，
 * 由转换器转成 {@code unmappedDeclarations}，最终导致拒绝加载，而不是被悄悄忽略。
 */
public final class MixinClassReader {

    private static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String OVERWRITE = "Lorg/spongepowered/asm/mixin/Overwrite;";
    private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    private static final String REDIRECT = "Lorg/spongepowered/asm/mixin/injection/Redirect;";
    private static final String MODIFY_ARG = "Lorg/spongepowered/asm/mixin/injection/ModifyArg;";
    private static final String MODIFY_VARIABLE = "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;";
    private static final String ACCESSOR = "Lorg/spongepowered/asm/mixin/gen/Accessor;";
    private static final String INVOKER = "Lorg/spongepowered/asm/mixin/gen/Invoker;";

    /** 无选择器的注解：注入点就是被注解方法自身的签名。 */
    private static final Map<String, dev.unimute.ir.UmIr.InjectionStrategy> SELF_SELECTING = Map.of(
            OVERWRITE, dev.unimute.ir.UmIr.InjectionStrategy.OVERWRITE,
            ACCESSOR, dev.unimute.ir.UmIr.InjectionStrategy.ACCESSOR,
            INVOKER, dev.unimute.ir.UmIr.InjectionStrategy.INVOKER);

    /** 带 {@code method} 选择器数组的注解。 */
    private static final Map<String, dev.unimute.ir.UmIr.InjectionStrategy> SELECTOR_DRIVEN = Map.of(
            INJECT, dev.unimute.ir.UmIr.InjectionStrategy.INJECT,
            REDIRECT, dev.unimute.ir.UmIr.InjectionStrategy.REDIRECT,
            MODIFY_ARG, dev.unimute.ir.UmIr.InjectionStrategy.MODIFY_ARG,
            MODIFY_VARIABLE, dev.unimute.ir.UmIr.InjectionStrategy.MODIFY_VARIABLE);

    public record Injection(String targetMember, dev.unimute.ir.UmIr.InjectionStrategy strategy, String location) {}

    /**
     * 空值注解（{@code @Nullable}/{@code @NonNull}/{@code @NotNull}）只描述可空性，不参与注入目标判定，
     * 归为无害：既不映射也不记为未映射声明。
     */
    private static final Set<String> HARMLESS_ANNOTATIONS = Set.of("Nullable", "NonNull", "NotNull");

    public record Unmapped(String declaration, String location, String reason) {}

    public record Declared(
            String className, List<String> targetClasses, List<Injection> injections, List<Unmapped> unmappable) {

        public boolean declaresMixinTargets() {
            return !targetClasses.isEmpty();
        }
    }

    private MixinClassReader() {}

    public static Declared read(String className, byte[] classBytes) {
        Collector collector = new Collector(className);
        new ClassReader(classBytes).accept(collector, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);
        return collector.finish();
    }

    private static final class Collector extends ClassVisitor {

        private final String className;
        private final List<String> targetClasses = new ArrayList<>();
        private final List<Injection> injections = new ArrayList<>();
        private final List<Unmapped> unmappable = new ArrayList<>();
        private boolean sawMixinAnnotation;

        Collector(String className) {
            super(Opcodes.ASM9);
            this.className = className;
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            if (MIXIN.equals(descriptor)) {
                sawMixinAnnotation = true;
                return new MixinAnnotationCollector(
                        values -> {
                            targetClasses.addAll(values.classNames);
                            if (!values.rawTargets.isEmpty()) {
                                targetClasses.addAll(values.rawTargets);
                            }
                        });
            }
            if (HARMLESS_ANNOTATIONS.contains(simpleName(descriptor))) {
                return null;
            }
            unmappable.add(new Unmapped(
                    simpleName(descriptor),
                    className + ".class",
                    "v1 未映射的 Mixin 类级注解"));
            return null;
        }

        @Override
        public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
            return new FieldVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                    if (HARMLESS_ANNOTATIONS.contains(simpleName(annotationDescriptor))) {
                        return null;
                    }
                    unmappable.add(new Unmapped(
                            simpleName(annotationDescriptor),
                            className + "#" + name,
                            "v1 未映射 Mixin 字段级注解"));
                    return null;
                }
            };
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] ex) {
            String member = name + descriptor;
            String location = className + "#" + member;
            return new MethodVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                    dev.unimute.ir.UmIr.InjectionStrategy selfSelecting = SELF_SELECTING.get(annotationDescriptor);
                    if (selfSelecting != null) {
                        injections.add(new Injection(member, selfSelecting, location + "@" + simpleName(annotationDescriptor)));
                        return null;
                    }
                    dev.unimute.ir.UmIr.InjectionStrategy selectorDriven = SELECTOR_DRIVEN.get(annotationDescriptor);
                    if (selectorDriven != null) {
                        return new SelectorCollector(selectors -> {
                            for (String selector : selectors.methods) {
                                if (!selector.contains("(")) {
                                    unmappable.add(new Unmapped(
                                            "injection-selector-without-descriptor",
                                            location + "@" + simpleName(annotationDescriptor),
                                            "选择器 \"" + selector + "\" 缺少方法描述符，无法在不猜测的前提下解析注入点"));
                                    continue;
                                }
                                injections.add(new Injection(
                                        selector, selectorDriven, location + "@" + simpleName(annotationDescriptor)));
                            }
                        });
                    }
                    if (HARMLESS_ANNOTATIONS.contains(simpleName(annotationDescriptor))) {
                        return null;
                    }
                    unmappable.add(new Unmapped(
                            simpleName(annotationDescriptor),
                            location + "@" + simpleName(annotationDescriptor),
                            "v1 未映射的 Mixin 方法级注解"));
                    return null;
                }
            };
        }

        Declared finish() {
            if (!sawMixinAnnotation) {
                return new Declared(className, List.of(), List.of(), List.of(new Unmapped(
                        "mixin-class-without-@Mixin",
                        className + ".class",
                        "Mixin 类缺少 @Mixin 注解，无法确定注入目标")));
            }
            List<Injection> sortedInjections = new ArrayList<>(injections);
            sortedInjections.sort((a, b) -> {
                int byMember = a.targetMember().compareTo(b.targetMember());
                return byMember != 0 ? byMember : a.location().compareTo(b.location());
            });
            List<Unmapped> sortedUnmapped = new ArrayList<>(unmappable);
            sortedUnmapped.sort((a, b) -> {
                int byDeclaration = a.declaration().compareTo(b.declaration());
                return byDeclaration != 0 ? byDeclaration : a.location().compareTo(b.location());
            });
            return new Declared(
                    className, List.copyOf(new TreeSet<>(targetClasses)), List.copyOf(sortedInjections), List.copyOf(sortedUnmapped));
        }
    }

    /** 收集 {@code @Mixin} 的 {@code value}/{@code targets}。 */
    private static final class MixinAnnotationCollector extends AnnotationVisitor {

        private final Consumer<Targets> sink;
        private final List<String> classNames = new ArrayList<>();
        private final List<String> rawTargets = new ArrayList<>();

        MixinAnnotationCollector(Consumer<Targets> sink) {
            super(Opcodes.ASM9);
            this.sink = sink;
        }

        @Override
        public void visit(String name, Object value) {
            if ("targets".equals(name) && value instanceof String target) {
                rawTargets.add(target);
            }
            if ("value".equals(name) && value instanceof Type type) {
                classNames.add(type.getClassName());
            }
        }

        @Override
        public AnnotationVisitor visitArray(String name) {
            if ("value".equals(name)) {
                return new AnnotationVisitor(Opcodes.ASM9) {
                    @Override
                    public void visit(String elementName, Object elementValue) {
                        if (elementValue instanceof Type type) {
                            classNames.add(type.getClassName());
                        }
                    }
                };
            }
            if ("targets".equals(name)) {
                return new AnnotationVisitor(Opcodes.ASM9) {
                    @Override
                    public void visit(String elementName, Object elementValue) {
                        if (elementValue instanceof String target) {
                            rawTargets.add(target);
                        }
                    }
                };
            }
            return null;
        }

        @Override
        public void visitEnd() {
            sink.accept(new Targets(classNames, rawTargets));
        }
    }

    private record Targets(List<String> classNames, List<String> rawTargets) {}

    /** 收集 {@code method = {...}} 选择器。 */
    private static final class SelectorCollector extends AnnotationVisitor {

        private final Consumer<Selectors> sink;
        private final List<String> methods = new ArrayList<>();

        SelectorCollector(Consumer<Selectors> sink) {
            super(Opcodes.ASM9);
            this.sink = sink;
        }

        @Override
        public void visit(String name, Object value) {
            if ("method".equals(name) && value instanceof String selector) {
                methods.add(selector);
            }
        }

        @Override
        public AnnotationVisitor visitArray(String name) {
            if (!"method".equals(name)) {
                return null;
            }
            return new AnnotationVisitor(Opcodes.ASM9) {
                @Override
                public void visit(String elementName, Object elementValue) {
                    if (elementValue instanceof String selector) {
                        methods.add(selector);
                    }
                }
            };
        }

        @Override
        public void visitEnd() {
            sink.accept(new Selectors(methods));
        }
    }

    private record Selectors(List<String> methods) {}

    private static String simpleName(String annotationDescriptor) {
        String withoutPackage = annotationDescriptor.substring(annotationDescriptor.lastIndexOf('/') + 1);
        return withoutPackage.substring(0, withoutPackage.length() - 1);
    }

    /** 便于测试与日志的规范顺序视图。 */
    public static Map<String, Integer> describe(Declared declared) {
        Map<String, Integer> summary = new LinkedHashMap<>();
        summary.put("targets", declared.targetClasses().size());
        summary.put("injections", declared.injections().size());
        summary.put("unmapped", declared.unmappable().size());
        return summary;
    }
}
