package dev.unimute.convert.member;

import dev.unimute.convert.MixinClassReader;
import dev.unimute.ir.UmIr;
import dev.unimute.preflight.selector.SelectorResolver;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Mixin <b>成员级注解</b>的承载：把 {@code @Shadow}/{@code @Unique}/{@code @Final}/{@code @Mutable}/{@code @Accessor}/
 * {@code @Invoker} 从「整件拒绝」变成「被识别、被记载、不再阻断转换」。
 *
 * <h2>为什么需要单独一层</h2>
 *
 * <p>{@link MixinClassReader} 的能力白名单只覆盖决定注入目标集合的注解；成员级注解描述的是「这个成员相对宿主成员
 * 的身份」（是影子声明、是 Mixin 私有、final 与否、是否生成访问桥），它<b>不改变注入目标集合</b>，
 * 因此旧口径把它记成未映射声明、按 CLS-006 整件拒绝——那是把「我们不理解的语义」和「不影响注入点的语义」混为一谈。
 * 本类把六个成员级注解读成带四要素的记载：<b>注解、成员、描述符、溯源</b>，四者缺一即无法审计这条声明从哪来。
 *
 * <h2>留痕的边界（写出来而不是假装没有）</h2>
 *
 * <p>UMIR v1（{@code schema/umir-v1.schema.json}）没有成员注解槽位，且本轮不允许改动 IR 与 schema。因此：
 *
 * <ul>
 *   <li>{@code @Accessor}/{@code @Invoker} 的行为语义已经由既有映射承载成 {@code ACCESSOR}/{@code INVOKER}
 *       注入目标，本类只补一条成员记载，不重复产出目标；</li>
 *   <li>{@code @Shadow}/{@code @Unique}/{@code @Final}/{@code @Mutable} 不产生注入目标（它们不是注入点），
 *       记载停留在 {@link Enrichment#members()} 的返回值里，供调用方与审计读取——
 *       这一步<b>不做字节码变换</b>，也不伪造一个语义不对的注入目标来「留痕」。</li>
 * </ul>
 *
 * <h2>无描述符选择器</h2>
 *
 * <p>{@code @Inject(method = "tick")} 这类缺少描述符的选择器同样不再在转换阶段整件拒绝：本类按
 * {@link SelectorResolver#parse(String)} 的第一阶段把「名字（无描述符）」识别为待宿主解析的候选，
 * 记为 {@link CarriedSelector} 并放进注入目标清单（成员文本保留裸名字，绝不猜描述符），
 * 第二阶段的宿主解析由 {@link SelectorResolver#resolve} 负责。
 */
public final class MemberAnnotations {

    /** Mixin 成员级注解散布在三个包里：影子/唯一/final/可写，以及生成访问桥的两个。 */
    public enum Kind {
        SHADOW("Lorg/spongepowered/asm/mixin/Shadow;", "宿主已有成员的空声明，Mixin 不生成实现"),
        UNIQUE("Lorg/spongepowered/asm/mixin/Unique;", "Mixin 私有成员，不并入宿主类"),
        FINAL("Lorg/spongepowered/asm/mixin/Final;", "被影子的成员在宿主里是 final"),
        MUTABLE("Lorg/spongepowered/asm/mixin/Mutable;", "被影子的 final 成员在运行期可被改写"),
        ACCESSOR("Lorg/spongepowered/asm/mixin/gen/Accessor;", "生成的字段读写桥（已映射为 ACCESSOR 注入目标）"),
        INVOKER("Lorg/spongepowered/asm/mixin/gen/Invoker;", "生成的方法调用桥（已映射为 INVOKER 注入目标）");

        private final String descriptor;
        private final String semantics;

        Kind(String descriptor, String semantics) {
            this.descriptor = descriptor;
            this.semantics = semantics;
        }

        public String descriptor() {
            return descriptor;
        }

        /** 注解简单名，与 {@link MixinClassReader.Unmapped#declaration()} 的取值同一口径。 */
        public String annotationName() {
            String simple = descriptor.substring(descriptor.lastIndexOf('/') + 1);
            return simple.substring(0, simple.length() - 1);
        }

        /** 这个注解对成员的语义；可写进拒绝理由或审计日志，不必回头读字节码。 */
        public String semantics() {
            return semantics;
        }
    }

    /** 一条成员级注解的记载：注解（{@link Kind}）、成员名、成员描述符、溯源四要素。 */
    public record MemberAnnotation(Kind kind, String member, String descriptor, UmIr.Origin origin) {
        public MemberAnnotation {
            Objects.requireNonNull(kind, "memberAnnotation.kind");
            requireText(member, "memberAnnotation.member");
            requireText(descriptor, "memberAnnotation.descriptor");
            Objects.requireNonNull(origin, "memberAnnotation.origin");
        }

        /** 是否落在方法上：方法描述符一定以 {@code (} 开头，字段描述符一定不是。 */
        public boolean onMethod() {
            return descriptor.startsWith("(");
        }
    }

    /**
     * 缺少描述符、等待宿主解析的选择器。
     *
     * @param selector 注解里写下的裸方法名（不含括号），绝不在这里补描述符
     * @param strategy 声明它的注入注解策略，用于第二阶段的插槽占用
     * @param handler  声明它的 Mixin 处理器成员（{@code name+descriptor}）
     * @param origin   声明位置：Mixin class 条目 + 处理器成员 + 注解名
     */
    public record CarriedSelector(String selector, UmIr.InjectionStrategy strategy, String handler, UmIr.Origin origin) {
        public CarriedSelector {
            requireText(selector, "carriedSelector.selector");
            Objects.requireNonNull(strategy, "carriedSelector.strategy");
            requireText(handler, "carriedSelector.handler");
            Objects.requireNonNull(origin, "carriedSelector.origin");
        }
    }

    /** 一次增强的结果：重建后的声明 + 成员记载 + 待宿主解析的选择器。三个列表都是确定性排序。 */
    public record Enrichment(
            MixinClassReader.Declared declared, List<MemberAnnotation> members, List<CarriedSelector> carried) {
        public Enrichment {
            Objects.requireNonNull(declared, "enrichment.declared");
            members = List.copyOf(Objects.requireNonNull(members, "enrichment.members"));
            carried = List.copyOf(Objects.requireNonNull(carried, "enrichment.carried"));
        }
    }

    private static final Map<String, Kind> KIND_BY_DESCRIPTOR = byDescriptor();

    /** 带 {@code method} 选择器数组的注解 → 注入策略；与 {@link MixinClassReader} 的白名单同一张表。 */
    private static final Map<String, UmIr.InjectionStrategy> SELECTOR_STRATEGY = Map.of(
            "Lorg/spongepowered/asm/mixin/injection/Inject;", UmIr.InjectionStrategy.INJECT,
            "Lorg/spongepowered/asm/mixin/injection/Redirect;", UmIr.InjectionStrategy.REDIRECT,
            "Lorg/spongepowered/asm/mixin/injection/ModifyArg;", UmIr.InjectionStrategy.MODIFY_ARG,
            "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;", UmIr.InjectionStrategy.MODIFY_VARIABLE);

    /** {@link MixinClassReader} 给无描述符选择器的声明名；被承载的选择器要把它从未映射里摘掉。 */
    private static final String SELECTOR_DECLARATION = "injection-selector-without-descriptor";

    private static final int FLAGS = ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES;

    private MemberAnnotations() {}

    /**
     * 读一遍 Mixin 类字节码：六个成员级注解记成 {@link MemberAnnotation}，缺描述符的选择器记成
     * {@link CarriedSelector}，并从 {@link MixinClassReader} 的未映射清单里摘掉这两类已被承载的条目。
     *
     * @param loader     来源加载器标识，写进每条记载的 {@link UmIr.Origin}
     * @param className  Mixin 类全限定名（点分），必须与 {@code classBytes} 里的类名一致
     * @param classEntry 制品内的类条目路径，写进 {@link UmIr.Origin#path()}
     * @param classBytes 类字节码；解析失败由 {@link ClassReader} 抛出，不转换为空结果
     */
    public static Enrichment enrich(String loader, String className, String classEntry, byte[] classBytes) {
        requireText(loader, "loader");
        requireText(className, "className");
        requireText(classEntry, "classEntry");
        Objects.requireNonNull(classBytes, "classBytes");
        MixinClassReader.Declared declared = MixinClassReader.read(className, classBytes);
        Collector collector = new Collector(loader, className, classEntry);
        new ClassReader(classBytes).accept(collector, FLAGS);
        return collector.finish(declared);
    }

    private static Map<String, Kind> byDescriptor() {
        Map<String, Kind> byDescriptor = new LinkedHashMap<>();
        for (Kind kind : Kind.values()) {
            byDescriptor.put(kind.descriptor(), kind);
        }
        return Map.copyOf(byDescriptor);
    }

    /** 把 (声明名, 位置) 拼成覆盖键：只有键完全相等才摘除，避免按理由文本耦合。 */
    private static String coverageKey(String declaration, String location) {
        return declaration + "|" + location;
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("成员记载字段不得为空: " + field);
        }
    }

    private static final class Collector extends ClassVisitor {

        private final String loader;
        private final String className;
        private final String classEntry;
        private final List<MemberAnnotation> members = new ArrayList<>();
        private final List<CarriedSelector> carried = new ArrayList<>();
        private final Set<String> covered = new TreeSet<>();

        Collector(String loader, String className, String classEntry) {
            super(Opcodes.ASM9);
            this.loader = loader;
            this.className = className;
            this.classEntry = classEntry;
        }

        @Override
        public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
            String location = className + "#" + name;
            return new FieldVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                    recordMember(annotationDescriptor, name, descriptor, location);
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
                    if (recordMember(annotationDescriptor, name, descriptor, location)) {
                        return null;
                    }
                    if (!SELECTOR_STRATEGY.containsKey(annotationDescriptor)) {
                        return null;
                    }
                    UmIr.InjectionStrategy strategy = SELECTOR_STRATEGY.get(annotationDescriptor);
                    String selectorLocation = location + "@" + simpleName(annotationDescriptor);
                    return new SelectorCollector(
                            selector -> carry(selector, strategy, member, selectorLocation));
                }
            };
        }

        /** 成员级注解 → 记载 + 覆盖键；返回是否命中，命中后不再把它当选择器载体处理。 */
        private boolean recordMember(String annotationDescriptor, String name, String descriptor, String location) {
            if (!KIND_BY_DESCRIPTOR.containsKey(annotationDescriptor)) {
                return false;
            }
            Kind kind = KIND_BY_DESCRIPTOR.get(annotationDescriptor);
            members.add(new MemberAnnotation(
                    kind,
                    name,
                    descriptor,
                    new UmIr.Origin(loader, classEntry, location + "@" + kind.annotationName())));
            // 与 MixinClassReader 的定位口径对齐：方法级未映射项带 "@注解名" 后缀，字段级不带。
            String unmappedLocation =
                    descriptor.startsWith("(") ? location + "@" + kind.annotationName() : location;
            covered.add(coverageKey(kind.annotationName(), unmappedLocation));
            return true;
        }

        /** 只有「名字（无描述符）」这一种选择器在这里被承载；显式描述符已由既有映射承载，正则/畸形留给残余。 */
        private void carry(String selector, UmIr.InjectionStrategy strategy, String handler, String selectorLocation) {
            SelectorResolver.Parsed parsed = SelectorResolver.parse(selector);
            if (!(parsed instanceof SelectorResolver.Parsed.Descriptorless descriptorless)) {
                return;
            }
            carried.add(new CarriedSelector(
                    descriptorless.name(), strategy, handler, new UmIr.Origin(loader, classEntry, selectorLocation)));
            covered.add(coverageKey(SELECTOR_DECLARATION, selectorLocation));
        }

        Enrichment finish(MixinClassReader.Declared declared) {
            List<MemberAnnotation> sortedMembers = new ArrayList<>(members);
            sortedMembers.sort(Comparator.comparing((MemberAnnotation member) -> member.kind().annotationName())
                    .thenComparing(MemberAnnotation::member)
                    .thenComparing(MemberAnnotation::descriptor)
                    .thenComparing(member -> member.origin().pointer()));
            List<CarriedSelector> sortedCarried = new ArrayList<>(carried);
            sortedCarried.sort(Comparator.comparing(CarriedSelector::selector)
                    .thenComparing(selector -> selector.strategy().name())
                    .thenComparing(CarriedSelector::handler)
                    .thenComparing(selector -> selector.origin().pointer()));
            return new Enrichment(
                    rebuild(declared, sortedCarried), sortedMembers, sortedCarried);
        }

        /**
         * 注入清单 = 既有注入 + 承载的无描述符选择器；未映射清单 = 摘掉已承载条目后的剩余；
         * 留痕清单原样带过——本层只动注入与未映射两类，被忽略的注解不参与运算但也不许在重建时蒸发。
         */
        private MixinClassReader.Declared rebuild(
                MixinClassReader.Declared declared, List<CarriedSelector> sortedCarried) {
            List<MixinClassReader.Injection> injections = new ArrayList<>(declared.injections());
            for (CarriedSelector selector : sortedCarried) {
                injections.add(new MixinClassReader.Injection(
                        selector.selector(), selector.strategy(), selector.origin().pointer()));
            }
            injections.sort(Comparator.comparing(MixinClassReader.Injection::targetMember)
                    .thenComparing(MixinClassReader.Injection::location));
            List<MixinClassReader.Unmapped> residual = new ArrayList<>();
            for (MixinClassReader.Unmapped item : declared.unmappable()) {
                if (!covered.contains(coverageKey(item.declaration(), item.location()))) {
                    residual.add(item);
                }
            }
            return new MixinClassReader.Declared(
                    declared.className(),
                    declared.targetClasses(),
                    List.copyOf(injections),
                    List.copyOf(residual),
                    declared.ignoredAnnotations());
        }
    }

    /** 收集 {@code method = {...}} 里的原始选择器文本，分类交给 {@link SelectorResolver#parse}。 */
    private static final class SelectorCollector extends AnnotationVisitor {

        private final java.util.function.Consumer<String> sink;
        private final List<String> selectors = new ArrayList<>();

        SelectorCollector(java.util.function.Consumer<String> sink) {
            super(Opcodes.ASM9);
            this.sink = sink;
        }

        @Override
        public void visit(String name, Object value) {
            if ("method".equals(name) && value instanceof String selector) {
                selectors.add(selector);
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
                        selectors.add(selector);
                    }
                }
            };
        }

        @Override
        public void visitEnd() {
            for (String selector : selectors) {
                sink.accept(selector);
            }
        }
    }

    private static String simpleName(String annotationDescriptor) {
        String withoutPackage = annotationDescriptor.substring(annotationDescriptor.lastIndexOf('/') + 1);
        return withoutPackage.substring(0, withoutPackage.length() - 1);
    }
}
