package dev.unimute.convert;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import dev.unimute.convert.member.MemberAnnotations;
import dev.unimute.ir.UmIr;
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

    /** {@code @Final}：成员级事实，成员侧由 {@code convert/member/MemberAnnotations} 承载。 */
    private static final String FINAL = "Lorg/spongepowered/asm/mixin/Final;";
    private static final String OVERWRITE = "Lorg/spongepowered/asm/mixin/Overwrite;";
    private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    private static final String REDIRECT = "Lorg/spongepowered/asm/mixin/injection/Redirect;";
    private static final String MODIFY_ARG = "Lorg/spongepowered/asm/mixin/injection/ModifyArg;";
    private static final String MODIFY_VARIABLE = "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;";
    /** {@code @ModifyConstant}：注入点固定是 {@code CONSTANT}，上游没有 {@code at} 元素（{@code ModifyConstant.java:95}）。 */
    private static final String MODIFY_CONSTANT = "Lorg/spongepowered/asm/mixin/injection/ModifyConstant;";
    private static final String ACCESSOR = "Lorg/spongepowered/asm/mixin/gen/Accessor;";
    private static final String INVOKER = "Lorg/spongepowered/asm/mixin/gen/Invoker;";

    /**
     * 无选择器的注解：注入点就是被注解方法自身的签名。
     *
     * <p>{@code @Accessor}/{@code @Invoker} <b>不在这里</b>——它们的目标是注解的 {@code value}（省略时按
     * {@code get/set/is/call} 前缀推导），不是被注解方法自己的名字。把两者混在一起会让 create 那种
     * {@code create$getCapturedFrustum()} 被拿去索引里查，查不到就报「模组的方法不存在」——
     * 而模组写法完全合规，那是把我们的读法错误写成模组的错。
     */
    private static final Map<String, dev.unimute.ir.UmIr.InjectionStrategy> SELF_SELECTING = Map.of(
            OVERWRITE, dev.unimute.ir.UmIr.InjectionStrategy.OVERWRITE);

    /** {@code @Accessor}/{@code @Invoker}：目标来自注解 value 或方法名前缀。 */
    private static final Map<String, dev.unimute.ir.UmIr.InjectionStrategy> GENERATED_ACCESSORS = Map.of(
            ACCESSOR, dev.unimute.ir.UmIr.InjectionStrategy.ACCESSOR,
            INVOKER, dev.unimute.ir.UmIr.InjectionStrategy.INVOKER);

    /** 带 {@code method} 选择器数组的注解。 */
    private static final Map<String, dev.unimute.ir.UmIr.InjectionStrategy> SELECTOR_DRIVEN = Map.of(
            INJECT, dev.unimute.ir.UmIr.InjectionStrategy.INJECT,
            REDIRECT, dev.unimute.ir.UmIr.InjectionStrategy.REDIRECT,
            MODIFY_ARG, dev.unimute.ir.UmIr.InjectionStrategy.MODIFY_ARG,
            MODIFY_VARIABLE, dev.unimute.ir.UmIr.InjectionStrategy.MODIFY_VARIABLE,
            MODIFY_CONSTANT, dev.unimute.ir.UmIr.InjectionStrategy.MODIFY_CONSTANT);

    /**
     * Mixin 家族的两个注解包前缀。落在包内的注解描述 Mixin 语义，v1 不认识的要显式拒绝；
     * 落在包外的一律按「不是模组的声明」留痕但不拒绝。
     */
    private static final String PSEUDO = "Lorg/spongepowered/asm/mixin/Pseudo;";

    /** Fabric 的侧别注解：{@code @Environment(EnvType.CLIENT|SERVER)} 只限制注解所在的那一侧。 */
    private static final String ENVIRONMENT = "Lnet/fabricmc/api/Environment;";

    private static final String ENV_TYPE = "Lnet/fabricmc/api/EnvType;";

    /**
     * 成员级 {@code @Unique} 在未映射清单里的稳定键。
     *
     * <p>与类级 {@code @Unique} 分开是判据要求，不是命名癖：两者是两件事、两枚码
     * （类级 {@code UNIQUE_CLASS_LEVEL_UNSUPPORTED}、成员级 {@code UNIQUE_MEMBER_UNSUPPORTED}），
     * 共用一个键的话报表按码聚合时分不出「模组给整类起了私有名字」与「模组有个私有成员」。
     */
    public static final String MEMBER_UNIQUE_DECLARATION = "mixinMember.unique";

    /**
     * 未解释端点的原文里，种类词与 {@code @At.target} 之间的分隔符。
     *
     * <p>为什么折在同一个槽里：IR 的 {@link UmIr.SliceAt} 只有「种类 + 原文」两格，没有第三格放 target；
     * 折在一起才让审计看到完整的声明原文。取回种类词的那一侧（{@code MixinSliceEndpoint#kind}）按本常量切，
     * 两处不许各写一份字面量。
     */
    static final String UNRECOGNIZED_TARGET_SEPARATOR = " target=";

    private static final String SLICE = "Lorg/spongepowered/asm/mixin/injection/Slice;";

    private static final String AT = "Lorg/spongepowered/asm/mixin/injection/At;";

    private static final List<String> MIXIN_FAMILY_PREFIXES =
            List.of("Lorg/spongepowered/asm/mixin/", "Lcom/llamalad7/mixinextras/");

    /**
     * 一条注入：目标成员、注解种类、位置，以及 {@code @Slice} 窗口。
     *
     * @param slice {@code @Slice} 的 from/to 投影；没写 slice 时为 {@code null}。
     *              写了但我们不解释的 {@code @At} 形态不会塌成 {@code null}——
     *              它带着 {@link UmIr.SliceAtKind#UNRECOGNIZED} 出来，由下游显式拒绝
     */
    /**
     * 一条注入目标。
     *
     * @param requireCount 注解里写明的 {@code require = N}；<b>没写是 {@code null}</b>，不是 0。
     *                     「没写」表示沿用配置的 {@code injectors.defaultRequire}，「写了 0」表示这一条
     *                     自己要求「零匹配也不算失败」——两者在上游是两个事实，用同一个数字会把
     *                     「模组没提要求」与「模组明说这里可以没有」折成一条。
     *                     负数（上游 {@code Inject.java:248} {@code public int require() default -1;}，
     *                     javadoc「default specified by the containing config」）与「没写」同义，
     *                     解析期折成 {@code null}，不让负数往下走。
     */
    public record Injection(
            String targetMember,
            dev.unimute.ir.UmIr.InjectionStrategy strategy,
            String location,
            dev.unimute.ir.UmIr.Slice slice,
            Integer requireCount) {

        public Injection(String targetMember, dev.unimute.ir.UmIr.InjectionStrategy strategy, String location) {
            this(targetMember, strategy, location, null, null);
        }

        public Injection(
                String targetMember,
                dev.unimute.ir.UmIr.InjectionStrategy strategy,
                String location,
                dev.unimute.ir.UmIr.Slice slice) {
            this(targetMember, strategy, location, slice, null);
        }
    }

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
            dev.unimute.ir.UmIr.Side side,
            OptionalInt priority) {

        public Declared {
            side = side == null ? dev.unimute.ir.UmIr.Side.BOTH : side;
            Objects.requireNonNull(priority, "declared.priority");
        }

        /** 没读到 {@code @Mixin(priority = N)} 的便捷构造：留空，交给生效优先级回落。 */
        public Declared(
                String className,
                List<String> targetClasses,
                List<Injection> injections,
                List<Unmapped> unmappable,
                List<IgnoredAnnotation> ignoredAnnotations,
                boolean optional,
                dev.unimute.ir.UmIr.Side side) {
            this(className, targetClasses, injections, unmappable, ignoredAnnotations, optional, side,
                    OptionalInt.empty());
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
        private OptionalInt priority = OptionalInt.empty();
        private dev.unimute.ir.UmIr.Side classSide = dev.unimute.ir.UmIr.Side.BOTH;

        Collector(String className) {
            super(Opcodes.ASM9);
            this.className = className;
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            if (FINAL.equals(descriptor)) {
                // @Final 是**成员级**事实（宿主里那个成员是 final），只在字段/方法上读得到目标名与描述符。
                // 写在类上拿不到成员，就不能退化成「本类整体 final」——那是把一个方法级事实放大成类级事实，
                // 注入层随后会把同类的所有落点都判成最高优先级。带码拒，把位置交出去。
                unmappable.add(new Unmapped(
                        "mixin-final-without-member",
                        className + ".class@Final",
                        "@Final 修饰的是成员事实（宿主里那个成员是 final），但这里写在类上："
                                + "拿不到被修饰成员的名字与描述符，不接受退化成类级声明"));
                return null;
            }
            if (MIXIN.equals(descriptor)) {
                sawMixinAnnotation = true;
                return new MixinAnnotationCollector(
                        values -> {
                            targetClasses.addAll(values.classNames);
                            if (!values.rawTargets.isEmpty()) {
                                targetClasses.addAll(values.rawTargets);
                            }
                            priority = values.priority();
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
            MemberFacts facts = new MemberFacts(className + "#" + name, "字段级");
            return new FieldVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                    MemberAnnotations.Kind kind = MemberAnnotations.kindOf(annotationDescriptor);
                    if (kind == null) {
                        classifyUnhandled(annotationDescriptor, className + "#" + name, "字段级");
                    } else {
                        facts.note(kind);
                    }
                    return null;
                }

                @Override
                public void visitEnd() {
                    facts.classifyRemaining();
                }
            };
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] ex) {
            String member = name + descriptor;
            String location = className + "#" + member;
            MemberFacts facts = new MemberFacts(location, "方法级");
            return new MethodVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                    // 成员级注解在这里只登记，等 visitEnd 统一分流：@Accessor/@Invoker 也算成员级，
                    // 判「这个成员是不是我们生成的桥」要用到同一个成员上的全部注解。
                    MemberAnnotations.Kind memberKind = MemberAnnotations.kindOf(annotationDescriptor);
                    if (memberKind != null) {
                        facts.note(memberKind);
                    }
                    dev.unimute.ir.UmIr.InjectionStrategy generated = GENERATED_ACCESSORS.get(annotationDescriptor);
                    if (generated != null) {
                        return new GeneratedAccessorCollector(target -> {
                            if (target == null) {
                                unmappable.add(new Unmapped(
                                        "mixin-accessor-without-name",
                                        location + "@" + simpleName(annotationDescriptor),
                                        "生成器注解没有显式 value，方法名也不符合 get/set/is/call 前缀约定，"
                                                + "推不出它要访问哪个字段或方法"));
                                return;
                            }
                            injections.add(new Injection(
                                    target, generated, location + "@" + simpleName(annotationDescriptor)));
                        }, name);
                    }
                    dev.unimute.ir.UmIr.InjectionStrategy selfSelecting = SELF_SELECTING.get(annotationDescriptor);
                    if (selfSelecting != null) {
                        injections.add(new Injection(member, selfSelecting, location + "@" + simpleName(annotationDescriptor)));
                        return null;
                    }
                    dev.unimute.ir.UmIr.InjectionStrategy selectorDriven = SELECTOR_DRIVEN.get(annotationDescriptor);
                    if (selectorDriven != null) {
                        return new SelectorCollector(selectors -> {
                            if (selectors.methods.isEmpty()) {
                                // 没有 method 选择器 = 我们定位不到它要注入哪个成员。丢下这条注入等于
                                // 「做了 0 处」而台账一条都不留，属于静默少做；记成未承载声明，
                                // 由 GapLedger 按「选择器不成形」走硬拒绝，把原文与位置交出去。
                                unmappable.add(new Unmapped(
                                        "injection-selector-absent",
                                        location + "@" + simpleName(annotationDescriptor),
                                        "注入注解没有给出 method 选择器：我们无法定位它要注入哪个成员，"
                                                + "静默丢掉这条注入会让模组少功能且不留痕"));
                                return;
                            }
                            for (String selector : selectors.methods) {
                                // 裸方法名（不带描述符）是 Mixin 的合规写法，必须原样下发：
                                // 判定「目标类里同名方法是否唯一」需要宿主索引，那是预检的活。
                                // 转换期丢成缺口等于把一条真实注入静默抹掉——比拒绝更贵。
                                injections.add(new Injection(
                                        selector,
                                        selectorDriven,
                                        location + "@" + simpleName(annotationDescriptor),
                                        selectors.slice,
                                        selectors.requireCount));
                            }
                        });
                    }
                    if (memberKind == null) {
                        classifyUnhandled(annotationDescriptor, location + "@" + simpleName(annotationDescriptor), "方法级");
                    }
                    return null;
                }

                @Override
                public void visitEnd() {
                    facts.classifyRemaining();
                }
            };
        }

        /**
         * 一个成员上出现过的成员级注解，等到 {@link #classifyRemaining()} 才分流。
         *
         * <p>为什么等到成员结束才判：判据是「这条注解的事实有没有载体」，而载体取决于<b>同一个成员上还有没有
         * 别的注解</b>——{@code @Accessor("x") @Mutable setX(int)} 里的 {@code @Mutable} 修饰的是我们生成的桥，
         * 不是宿主字段。逐条注解各自判一次看不到这层上下文，会把一条已承载的事实记成未承载声明，
         * 而重复记账的后果是 CLS-006 把整件正常制品判死。
         */
        private final class MemberFacts {

            private final String location;
            private final String level;
            private final Set<MemberAnnotations.Kind> kinds = EnumSet.noneOf(MemberAnnotations.Kind.class);
            private final Set<MemberAnnotations.Kind> seen = new LinkedHashSet<>();

            MemberFacts(String location, String level) {
                this.location = location;
                this.level = level;
            }

            /** 记下一条成员级注解；分支是「这个成员的注解集合」，同一个成员上出现两次只算一次。 */
            void note(MemberAnnotations.Kind kind) {
                kinds.add(kind);
                seen.add(kind);
            }

            /**
             * 分流剩下的条目：事实已进 IR 并被消费的不再记未承载声明，没有载体的照旧记。
             *
             * <p>判据只有一份，在 {@link MemberAnnotations#carriesMemberFacts}（那里逐条写了载体与消费点）。
             * 这里不重复实现：两份判据并存迟早会分叉，而分叉的那一份会把「已承载」重新变成重复记账。
             */
            void classifyRemaining() {
                boolean carried = MemberAnnotations.carriesMemberFacts(kinds);
                for (MemberAnnotations.Kind kind : seen) {
                    if (carried && kind != MemberAnnotations.Kind.UNIQUE) {
                        continue;
                    }
                    unmappable.add(new Unmapped(
                            MemberAnnotations.unmappedDeclaration(kind),
                            annotationLocation(kind),
                            "成员级 @" + kind.annotationName() + "（" + level + "）：" + kind.semantics()
                                    + "；UMIR v1 没有装这条事实的槽，按能力缺口记我方债、继续加载，"
                                    + "启动摘要里逐条点名，--strict 才中止"));
                }
            }

            /** 与 {@code MemberAnnotations} 的溯源口径一致：字段不带后缀，方法带 {@code @注解名}。 */
            private String annotationLocation(MemberAnnotations.Kind kind) {
                return "字段级".equals(level) ? location : location + "@" + kind.annotationName();
            }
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
                        classSide,
                        OptionalInt.empty());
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
                    classSide,
                    priority);
        }
    }

    /**
     * 收集 {@code @Mixin} 的 {@code value}/{@code targets}/{@code priority}。
     *
     * <p>{@code priority} 的口径：<b>没写就是空</b>，绝不填上游缺省 1000——填了就分不清「模组声明 1000」与
     * 「我们没读到」，而这两件事在「谁该先应用、同落点谁接管」上是相反的证据。负值不接受：上游用「越小越先
     * 应用」，负数没有语义可言，猜一个等于替模组决定抢占顺序。
     */
    private static final class MixinAnnotationCollector extends AnnotationVisitor {

        private final Consumer<Targets> sink;
        private final List<String> classNames = new ArrayList<>();
        private final List<String> rawTargets = new ArrayList<>();
        private OptionalInt priority = OptionalInt.empty();

        MixinAnnotationCollector(Consumer<Targets> sink) {
            super(Opcodes.ASM9);
            this.sink = sink;
        }

        @Override
        public void visit(String name, Object value) {
            if ("targets".equals(name) && value instanceof String target) {
                rawTargets.add(targetName(target));
            }
            if ("value".equals(name) && value instanceof Type type) {
                classNames.add(type.getClassName());
            }
            if ("priority".equals(name) && value instanceof Integer declared) {
                if (declared < 0) {
                    throw new IllegalArgumentException(
                            "@Mixin(priority = " + declared + ") 为负：上游语义是「数值越小越先应用」，"
                                    + "负数没有可依据的解释，我们不猜它的抢占顺序");
                }
                priority = OptionalInt.of(declared);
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
                            rawTargets.add(targetName(target));
                        }
                    }
                };
            }
            return null;
        }

        @Override
        public void visitEnd() {
            sink.accept(new Targets(classNames, rawTargets, priority));
        }
    }

    private record Targets(List<String> classNames, List<String> rawTargets, OptionalInt priority) {}

    /**
     * {@code @Mixin(targets = ...)} 的字符串写法有两种，都要落到点分名。
     *
     * <p>上游 {@code @Mixin.targets} 是 {@code String[]}，模组常写内部名 {@code a/b/C}（sodium 0.5.13 的
     * {@code OutlineVertexConsumerMixin} 就写 {@code net/minecraft/class_4618$class_4586}），也有人写描述符
     * {@code La/b/C;}。UMIR 的 {@code InjectionTarget.targetClass} 是点分名，留着斜杠或 {@code L…;} 时
     * 下游按类名查索引永远查不到——那会被报成「目标类解析不到」，看起来像索引缺类，其实是我们的转换没归一。
     * 这里只做形态归一，不做任何映射：换名仍然只由 refmap 与 {@code TargetProjection} 决定。
     */
    private static String targetName(String target) {
        String text = target.trim();
        if (text.length() > 2 && text.startsWith("L") && text.endsWith(";")) {
            text = text.substring(1, text.length() - 1);
        }
        return text.replace('/', '.');
    }

    /** 收集 {@code method = {...}} 选择器。 */
    /**
     * {@code @Accessor}/{@code @Invoker}：目标是注解 {@code value}；省略时按 Mixin 的前缀约定推导
     * （{@code get}/{@code set}/{@code is} → 字段，{@code call} → 方法），模组自有的 {@code create$} 前缀先剥掉。
     *
     * <p>推导不出来就报 {@code mixin-accessor-without-name}——那是「我们推不出来」，不是「模组写错」，
     * 所以进能力缺口而不是制品缺陷。
     */
    private static final class GeneratedAccessorCollector extends AnnotationVisitor {

        private final Consumer<String> sink;
        private final String methodName;
        private String declared;

        GeneratedAccessorCollector(Consumer<String> sink, String methodName) {
            super(Opcodes.ASM9);
            this.sink = sink;
            this.methodName = methodName;
        }

        @Override
        public void visit(String name, Object value) {
            if ("value".equals(name) && value instanceof String text && !text.isBlank()) {
                declared = text;
            }
        }

        @Override
        public void visitEnd() {
            sink.accept(declared != null ? declared : derive(methodName));
        }

        private static String derive(String methodName) {
            String simple = methodName.substring(methodName.lastIndexOf('$') + 1);
            for (String prefix : new String[] {"get", "set", "is", "call"}) {
                if (simple.length() > prefix.length()
                        && simple.startsWith(prefix)
                        && Character.isUpperCase(simple.charAt(prefix.length()))) {
                    String rest = simple.substring(prefix.length());
                    // 全大写是常量名，不是驼峰：`getMAX_COUNT` 推成 `mAX_COUNT` 在任何命名空间里都拼不出来，
                    // 那不是「目标不存在」，是我们自己把名字改坏了。`inject/GeneratedNames` 里同一件事早就
                    // 带着这道保护（`allUpperCase ? rest : …`），这里补齐成同一判据。
                    if (rest.equals(rest.toUpperCase(java.util.Locale.ROOT))) {
                        return rest;
                    }
                    return Character.toLowerCase(rest.charAt(0)) + rest.substring(1);
                }
            }
            return null;
        }
    }

    private static final class SelectorCollector extends AnnotationVisitor {

        private final Consumer<Selectors> sink;
        private final List<String> methods = new ArrayList<>();
        private UmIr.SliceAt sliceFrom;
        private UmIr.SliceAt sliceTo;
        private Integer requireCount;

        SelectorCollector(Consumer<Selectors> sink) {
            super(Opcodes.ASM9);
            this.sink = sink;
        }

        @Override
        public void visit(String name, Object value) {
            if ("method".equals(name) && value instanceof String selector) {
                methods.add(selector);
            }
            // require 是整数元素（上游 Inject.java:248 的 int require()），缺省不出现——不出现与写着 0 是两件事。
            // 负数即「用配置的 defaultRequire」，与不出现同义，所以在解析期折成 null，不把负数带下去。
            if ("require".equals(name) && value instanceof Integer declared) {
                requireCount = declared < 0 ? null : declared;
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
        public AnnotationVisitor visitAnnotation(String name, String descriptor) {
            if (!SLICE.equals(descriptor)) {
                return null;
            }
            return new AnnotationVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String element, String atDescriptor) {
                    if (!AT.equals(atDescriptor)) {
                        return null;
                    }
                    AtCollector at = new AtCollector();
                    if ("from".equals(element)) {
                        at.sink = value -> sliceFrom = value;
                    } else if ("to".equals(element)) {
                        at.sink = value -> sliceTo = value;
                    }
                    return at;
                }
            };
        }

        @Override
        public void visitEnd() {
            sink.accept(new Selectors(methods, slice(sliceFrom, sliceTo), requireCount));
        }
    }

    /**
     * 两端至少有一个才构成 slice；都没写就是没写 slice。
     *
     * <p>「写了但不认」不在这里塌成 null：{@link AtCollector} 把不认识的种类记成
     * {@link UmIr.SliceAtKind#UNRECOGNIZED} 并保留原文，下游据此显式拒绝。
     */
    @dev.unimute.check.ExplicitAbstain(clause = "CLS-003",
            reason = "两端都没写就是「没写 slice」，用 null 表示是 IR 的约定值而不是丢弃；"
                    + "写了但我们不解释的 @At 种类不塌成 null，带 UNRECOGNIZED 出来交给下游拒绝")
    private static UmIr.Slice slice(UmIr.SliceAt from, UmIr.SliceAt to) {
        if (from == null && to == null) {
            return null;
        }
        return new UmIr.Slice(from, to);
    }

    /** 收集一个 {@code @At}：种类、目标、ordinal、args。 */
    private static final class AtCollector extends AnnotationVisitor {

        private Consumer<UmIr.SliceAt> sink = value -> {};
        private String kind;
        private String target;
        private int ordinal = -1;
        private final List<String> args = new ArrayList<>();

        AtCollector() {
            super(Opcodes.ASM9);
        }

        @Override
        public void visit(String name, Object value) {
            if ("value".equals(name) && value instanceof String text) {
                kind = text;
            }
            if ("target".equals(name) && value instanceof String text) {
                target = text;
            }
            if ("ordinal".equals(name) && value instanceof Integer number) {
                ordinal = number;
            }
        }

        @Override
        public AnnotationVisitor visitArray(String name) {
            if (!"args".equals(name)) {
                return null;
            }
            return new AnnotationVisitor(Opcodes.ASM9) {
                @Override
                public void visit(String elementName, Object elementValue) {
                    if (elementValue instanceof String text) {
                        args.add(text);
                    }
                }
            };
        }

        @Override
        public void visitEnd() {
            String raw = kind == null || kind.isBlank() ? "UNSPECIFIED" : kind.trim();
            UmIr.SliceAtKind mapped = switch (raw) {
                case "INVOKE" -> UmIr.SliceAtKind.INVOKE;
                case "FIELD" -> UmIr.SliceAtKind.FIELD;
                case "NEW" -> UmIr.SliceAtKind.NEW;
                case "INSTANTIATE" -> UmIr.SliceAtKind.INSTANTIATE;
                case "CONSTANT" -> UmIr.SliceAtKind.CONSTANT;
                case "JUMP" -> UmIr.SliceAtKind.JUMP;
                default -> UmIr.SliceAtKind.UNRECOGNIZED;
            };
            // 不认识的种类把原文放进 target：SliceAt 构造器要求 UNRECOGNIZED 必须带原文，
            // 这样「我们没解释哪一种」在审计里可读，而不是一个空壳。
            String carried = mapped == UmIr.SliceAtKind.UNRECOGNIZED
                    ? (target == null || target.isBlank() ? raw : raw + UNRECOGNIZED_TARGET_SEPARATOR + target)
                    : (target == null ? "" : target);
            sink.accept(new UmIr.SliceAt(mapped, carried, ordinal, args));
        }
    }

    private record Selectors(List<String> methods, UmIr.Slice slice, Integer requireCount) {}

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
