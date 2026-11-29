package dev.unimute.convert;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 * 从字节码读取 Mixin 声明，并把类/字段/方法上的注解按<b>家族</b>分成三桶。
 *
 * <ol>
 *   <li><b>已映射</b>：{@code @Mixin} 与决定注入目标集合的六个注解，照旧产出目标或选择器；</li>
 *   <li><b>Mixin 家族</b>（{@code org.spongepowered.asm.mixin.**}、{@code com.llamalad7.mixinextras.**}）里
 *       本类还不实现的部分（{@code @WrapOperation}、{@code @Pseudo}、{@code @Dynamic}……）进入
 *       {@code unmappable}，由转换器转成 {@code unmappedDeclarations} 并拒绝加载——不认识 Mixin 语义就放行，
 *       等于静默改变模组行为；</li>
 *   <li><b>其余一切注解</b>（{@code java.lang.Deprecated}、{@code @Generated}、{@code net.minecraft.class_5996}
 *       这类混淆名标记、{@code androidx.annotation.*}、空值注解……）不是模组对宿主的声明：既不映射也不拒绝，
 *       但逐条记进 {@link Declared#ignoredAnnotations()}，调用方可以原样写进审计信息，不允许静默丢弃。</li>
 * </ol>
 *
 * <p>判据是注解的<b>包路径</b>而不是简单名：第三方模组自带一个叫 {@code Shadow} 的注解不构成 Mixin 语义，
 * 反过来 {@code mixinextras} 里的注解即使 v1 没实现也必须拒绝。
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

    /**
     * Mixin 家族的两个注解包前缀。落在包内的注解描述 Mixin 语义，v1 不认识的要显式拒绝；
     * 落在包外的一律按「不是模组的声明」留痕但不拒绝。
     */
    private static final String PSEUDO = "Lorg/spongepowered/asm/mixin/Pseudo;";

    /** Fabric 的侧别注解：{@code @Environment(EnvType.CLIENT|SERVER)} 只限制注解所在的那一侧。 */
    private static final String ENVIRONMENT = "Lnet/fabricmc/api/Environment;";

    private static final String ENV_TYPE = "Lnet/fabricmc/api/EnvType;";

    private static final List<String> MIXIN_FAMILY_PREFIXES =
            List.of("Lorg/spongepowered/asm/mixin/", "Lcom/llamalad7/mixinextras/");

    public record Injection(String targetMember, dev.unimute.ir.UmIr.InjectionStrategy strategy, String location) {}

    /**
     * 一条被忽略的注解：注解简单名 + 位置。忽略不等于丢弃——空值注解、{@code @Deprecated}、
     * 混淆名标记注解都只描述宿主侧的既有事实，不改变任何注入目标，因此不参与拒绝，
     * 但要能回答「这行字节码上的注解去哪了」。
     */
    public record IgnoredAnnotation(String annotation, String location) {}

    public record Unmapped(String declaration, String location, String reason) {}

    /**
     * 一次读取的结果。
     *
     * @param unmappable        Mixin 家族里 v1 未实现的声明，非空即拒绝加载（CLS-006）
     * @param ignoredAnnotations 非 Mixin 家族注解的留痕；空不代表没有注解，只代表没有这类注解
     * @param side              类级 {@code @Environment} 声明的侧别；没写就是 {@link UmIr.Side#BOTH}
     */
    public record Declared(
            String className,
            List<String> targetClasses,
            List<Injection> injections,
            List<Unmapped> unmappable,
            List<IgnoredAnnotation> ignoredAnnotations,
            boolean optional,
            dev.unimute.ir.UmIr.Side side) {

        public Declared {
            side = side == null ? dev.unimute.ir.UmIr.Side.BOTH : side;
        }

        /** 只关心四要素的调用方（成员注解承载层的重建）：被忽略的注解不参与它的运算。 */
        public Declared(
                String className,
                List<String> targetClasses,
                List<Injection> injections,
                List<Unmapped> unmappable) {
            this(className, targetClasses, injections, unmappable, List.of(), false, dev.unimute.ir.UmIr.Side.BOTH);
        }

        /** 带留痕、无 @Pseudo 的便捷构造。 */
        public Declared(
                String className,
                List<String> targetClasses,
                List<Injection> injections,
                List<Unmapped> unmappable,
                List<IgnoredAnnotation> ignoredAnnotations) {
            this(className, targetClasses, injections, unmappable, ignoredAnnotations, false,
                    dev.unimute.ir.UmIr.Side.BOTH);
        }

        public Declared(
                String className,
                List<String> targetClasses,
                List<Injection> injections,
                List<Unmapped> unmappable,
                List<IgnoredAnnotation> ignoredAnnotations,
                boolean optional) {
            this(className, targetClasses, injections, unmappable, ignoredAnnotations, optional,
                    dev.unimute.ir.UmIr.Side.BOTH);
        }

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
        private final List<IgnoredAnnotation> ignored = new ArrayList<>();
        private boolean sawMixinAnnotation;
        private boolean optional;
        private dev.unimute.ir.UmIr.Side classSide = dev.unimute.ir.UmIr.Side.BOTH;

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
            if (ENVIRONMENT.equals(descriptor)) {
                // @Environment 是明确的侧别声明，UMIR 的 MixinClass.side 有对应槽位：承载而不是留痕。
                return new AnnotationVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitEnum(String name, String enumDescriptor, String value) {
                        if ("value".equals(name) && ENV_TYPE.equals(enumDescriptor)) {
                            classSide = switch (value) {
                                case "CLIENT" -> dev.unimute.ir.UmIr.Side.CLIENT;
                                case "SERVER" -> dev.unimute.ir.UmIr.Side.SERVER;
                                default -> dev.unimute.ir.UmIr.Side.BOTH;
                            };
                        }
                    }
                };
            }
            if (PSEUDO.equals(descriptor)) {
                // @Pseudo 是「目标类可以不存在」的显式声明，UMIR 有对应插槽，因此是承载而不是缺口。
                optional = true;
                return null;
            }
            classifyUnhandled(descriptor, className + ".class", "类级");
            return null;
        }

        @Override
        public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
            return new FieldVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                    classifyUnhandled(annotationDescriptor, className + "#" + name, "字段级");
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
                                // 裸方法名（不带描述符）是 Mixin 的合规写法，必须原样下发：
                                // 判定「目标类里同名方法是否唯一」需要宿主索引，那是预检的活。
                                // 转换期丢成缺口等于把一条真实注入静默抹掉——比拒绝更贵。
                                injections.add(new Injection(
                                        selector, selectorDriven, location + "@" + simpleName(annotationDescriptor)));
                            }
                        });
                    }
                    classifyUnhandled(annotationDescriptor, location + "@" + simpleName(annotationDescriptor), "方法级");
                    return null;
                }
            };
        }

        /**
         * 已映射的注解不走这里。Mixin 家族的其余注解是「v1 未实现的语义缺口」，记成未映射声明；
         * 包外注解不是模组对宿主的声明，只留痕。
         */
        private void classifyUnhandled(String descriptor, String location, String level) {
            String annotation = simpleName(descriptor);
            if (isMixinFamily(descriptor)) {
                unmappable.add(new Unmapped(annotation, location, "Mixin 家族注解，v1 未实现（" + level + "）"));
                return;
            }
            ignored.add(new IgnoredAnnotation(annotation, location));
        }

        Declared finish() {
            List<IgnoredAnnotation> sortedIgnored = new ArrayList<>(ignored);
            sortedIgnored.sort((a, b) -> {
                int byAnnotation = a.annotation().compareTo(b.annotation());
                return byAnnotation != 0 ? byAnnotation : a.location().compareTo(b.location());
            });
            if (!sawMixinAnnotation) {
                return new Declared(
                        className,
                        List.of(),
                        List.of(),
                        List.of(new Unmapped(
                                "mixin-class-without-@Mixin",
                                className + ".class",
                                "Mixin 类缺少 @Mixin 注解，无法确定注入目标")),
                        List.copyOf(sortedIgnored),
                        optional,
                        classSide);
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
                    className,
                    List.copyOf(new TreeSet<>(targetClasses)),
                    List.copyOf(sortedInjections),
                    List.copyOf(sortedUnmapped),
                    List.copyOf(sortedIgnored),
                    optional,
                    classSide);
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

    /** 判据是包路径前缀，不是简单名：同名的第三方注解没有 Mixin 语义。 */
    private static boolean isMixinFamily(String annotationDescriptor) {
        for (String prefix : MIXIN_FAMILY_PREFIXES) {
            if (annotationDescriptor.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** 便于测试与日志的规范顺序视图。 */
    public static Map<String, Integer> describe(Declared declared) {
        Map<String, Integer> summary = new LinkedHashMap<>();
        summary.put("targets", declared.targetClasses().size());
        summary.put("injections", declared.injections().size());
        summary.put("unmapped", declared.unmappable().size());
        summary.put("ignoredAnnotations", declared.ignoredAnnotations().size());
        return summary;
    }
}
