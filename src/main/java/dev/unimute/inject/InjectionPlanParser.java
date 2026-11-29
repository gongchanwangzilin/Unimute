package dev.unimute.inject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 注入计划解析入口：读一个 Mixin 类的字节码，把它的注入注解翻成 {@link InjectionPlan}。
 *
 * <p>这是"注解 → 字节码变换"迁移的骨架：只产出结构化计划，不做任何字节码改写。判定纪律：
 *
 * <ol>
 *   <li><b>不确定就拒绝</b>。本骨架没有声明支持的注解、元素、注入点种类，一律成为带 reason 的
 *       {@link InjectionRejection}，不会出现"看起来支持、实际忽略"的路径。</li>
 *   <li><b>整类要么全成，要么拒绝</b>。类里只要有一条拒绝，{@link InjectionPlanResult.Rejected} 就
 *       不携带任何计划（CLS-006），调用方无法挑着用。</li>
 *   <li><b>不抛未捕获异常</b>。字节码不可解析、注解写错、目标不存在都是结果对象的一部分，
 *       调用方不需要用 try/catch 才能处理失败。</li>
 *   <li><b>结果确定</b>。计划按 {@code targetClass → targetMethod → targetDescriptor → kind → handler → at}
 *       排序，拒绝按 {@code code → declaration → reason} 排序，与字节码里的声明顺序无关。</li>
 *   <li><b>只管注入声明</b>。{@code @Shadow}/{@code @Unique}/{@code @Final} 这类声明注解与外部注解
 *       （{@code @Nullable} 等）不是注入，跳过；injection 包里本层不支持的注解（{@code @ModifyConstant}、
 *       {@code @WrapOperation} 等）仍然按未映射显式拒绝。判据见
 *       {@link #isInjectionDeclaration(String)}。</li>
 * </ol>
 *
 * <p>能力边界（每条注解支持到哪一步）见同包 {@code package-info.java}。
 */
public final class InjectionPlanParser {

    /** 注入注解所在的命名空间：{@code @Inject}/{@code @Redirect}/{@code @ModifyArg} 等。 */
    private static final String INJECTION_NAMESPACE = "Lorg/spongepowered/asm/mixin/injection/";

    /** 生成式注解（{@code @Accessor}/{@code @Invoker}）的命名空间。 */
    private static final String GEN_NAMESPACE = "Lorg/spongepowered/asm/mixin/gen/";

    /** {@code @Overwrite} 不在 injection 包里，但它同样是一条注入声明。 */
    private static final String OVERWRITE_DESCRIPTOR = "Lorg/spongepowered/asm/mixin/Overwrite;";

    /**
     * injection 包里不是注入注解、只能作为别的注解元素的类型：{@code @At} 与 {@code @Slice} 描述注入点，
     * {@code @Desc}、{@code @Coerce}、{@code @Local}、{@code @Constant} 是选择器/局部变量说明。
     * 它们出现在方法上不是注入声明，本层不该判成"未映射的注入注解"。
     */
    private static final Set<String> INJECTION_HELPERS = Set.of(
            INJECTION_NAMESPACE + "At;",
            INJECTION_NAMESPACE + "At$Shift;",
            INJECTION_NAMESPACE + "At$Specifier;",
            INJECTION_NAMESPACE + "Slice;",
            INJECTION_NAMESPACE + "Desc;",
            INJECTION_NAMESPACE + "Coerce;",
            INJECTION_NAMESPACE + "Local;",
            INJECTION_NAMESPACE + "Constant;",
            INJECTION_NAMESPACE + "Unresolved;");

    private final Map<String, InjectionAnnotationParser> parsers;

    /** 由别的通道承担的注入注解：不解析也不拒绝。 */
    private final Set<String> delegated;

    /** 七个解析器：{@code @Inject}、{@code @Redirect}、{@code @Overwrite}、{@code @ModifyArg}、
     * {@code @ModifyVariable}、{@code @Accessor}、{@code @Invoker}。 */
    public InjectionPlanParser() {
        this(List.of(
                new InjectParser(),
                new RedirectParser(),
                new OverwriteParser(),
                new ModifyArgParser(),
                new ModifyVariableParser(),
                new AccessorParser(),
                new InvokerParser()),
                Set.of());
    }

    /**
     * 自定义解析器集合，用于测试与逐步替换某类注解的解析。
     *
     * @throws IllegalArgumentException 同一个注解描述符注册了多个解析器
     */
    public InjectionPlanParser(List<InjectionAnnotationParser> registered) {
        this(registered, Set.of());
    }

    /**
     * 自定义解析器集合 + 交给别的通道承担的注解描述符。
     *
     * <p>{@code delegated} 里的注解在这一趟里既不解析也不拒绝：装配方（{@link InjectionEngine}）把
     * 实参族 {@code @ModifyArg}/{@code @ModifyArgs}/{@code @ModifyVariable} 交给
     * {@link dev.unimute.inject.arg.ArgInjectionParser}，本通道再报一次"未映射"就是重复记账。
     * 委托关系由调用方显式给出，解析器自己不猜。
     */
    public InjectionPlanParser(List<InjectionAnnotationParser> registered, Set<String> delegated) {
        Map<String, InjectionAnnotationParser> byDescriptor = new LinkedHashMap<>();
        for (InjectionAnnotationParser parser : registered) {
            InjectionAnnotationParser previous = byDescriptor.put(parser.descriptor(), parser);
            if (previous != null) {
                throw new IllegalArgumentException("同一注解注册了多个解析器: " + parser.descriptor());
            }
        }
        this.parsers = Map.copyOf(byDescriptor);
        this.delegated = Set.copyOf(delegated);
    }

    /**
     * 解析一个 Mixin 类的字节码。
     *
     * @param classBytes 类文件字节
     * @param inventory  宿主方法清单，用于核对目标成员是否存在
     */
    public InjectionPlanResult parse(byte[] classBytes, TargetMethodInventory inventory) {
        return parse(classBytes, inventory, TargetNameTranslation.IDENTITY);
    }

    /**
     * 带目标名翻译的解析：{@code @Mixin} 写的目标名先过翻译器，再进成员核对。
     *
     * <p>翻译的四类结局在这里分叉：翻了就用翻出来的键；制品自有类按原名找；「本版本没有」与
     * 「我方没索引」各记一条拒绝码，绝不并成一个 —— 前者的修复动作是改模组，后者是修我们的索引。
     */
    public InjectionPlanResult parse(
            byte[] classBytes, TargetMethodInventory inventory, TargetNameTranslation translation) {
        Objects.requireNonNull(classBytes, "classBytes");
        Objects.requireNonNull(inventory, "inventory");
        MixinScanner.Scan scan;
        try {
            scan = MixinScanner.scan(classBytes);
        } catch (RuntimeException malformed) {
            return refuseUnreadableClass(malformed);
        }

        List<InjectionRejection> rejections = new ArrayList<>();
        if (!scan.hasMixin()) {
            rejections.add(new InjectionRejection(
                    InjectionRejectionCode.MIXIN_ANNOTATION_MISSING,
                    scan.className(),
                    "<class>",
                    "类上没有 @Mixin 注解，无法确定注入目标类"));
        }
        if (scan.targetClasses().isEmpty()) {
            rejections.add(new InjectionRejection(
                    InjectionRejectionCode.MIXIN_TARGETS_MISSING,
                    scan.className(),
                    "<class>",
                    "@Mixin 没有声明 value/targets，骨架不推断目标类"));
        }
        for (MixinScanner.Annotated annotation : scan.classLevel()) {
            if (isInjectionDeclaration(annotation.descriptor())) {
                rejections.add(refuseUnmapped(scan.className(), annotation, "类级"));
            }
        }
        for (MixinScanner.Annotated annotation : scan.fieldLevel()) {
            if (isInjectionDeclaration(annotation.descriptor())) {
                rejections.add(refuseUnmapped(scan.className(), annotation, "字段级"));
            }
        }

        List<String> resolvedTargets = new ArrayList<>();
        for (String requested : scan.targetClasses()) {
            TargetNameTranslation.Outcome outcome = translation.translate(requested);
            if (outcome instanceof TargetNameTranslation.Outcome.Translated translated) {
                resolvedTargets.add(translated.internalName());
            } else if (outcome instanceof TargetNameTranslation.Outcome.ModOwnClass own) {
                resolvedTargets.add(own.internalName());
            } else if (outcome instanceof TargetNameTranslation.Outcome.NotInVersion missing) {
                rejections.add(new InjectionRejection(
                        InjectionRejectionCode.TARGET_CLASS_NOT_IN_VERSION,
                        scan.className(),
                        requested.replace('/', '.'),
                        "目标类 " + requested + " 在本版本里不存在：" + missing.evidence()
                                + "；这是模组指定了本版本没有的类"));
            } else if (outcome instanceof TargetNameTranslation.Outcome.NotIndexed uncovered) {
                rejections.add(new InjectionRejection(
                        InjectionRejectionCode.TARGET_CLASS_NOT_INDEXED,
                        scan.className(),
                        requested.replace('/', '.'),
                        "目标类 " + requested + " 的命名空间我方索引没覆盖，无法判断它是否存在："
                                + uncovered.evidence() + "；这是我们没看清，不是模组的问题"));
            } else {
                rejections.add(new InjectionRejection(
                        InjectionRejectionCode.TARGET_CLASS_ABSENT,
                        scan.className(),
                        requested.replace('/', '.'),
                        "目标类名翻译给了一个本层不认识的结局 " + outcome + "，按「不确定就拒绝」处理"));
            }
        }

        List<InjectionPlan> plans = new ArrayList<>();
        if (scan.hasMixin() && !resolvedTargets.isEmpty()) {
            for (MixinScanner.Handler handler : scan.handlers()) {
                ParseContext context = new ParseContext(
                        scan.className(),
                        handler.name(),
                        handler.descriptor(),
                        resolvedTargets,
                        inventory,
                        translation);
                for (MixinScanner.Annotated annotation : handler.annotations()) {
                    if (!isInjectionDeclaration(annotation.descriptor())
                            || delegated.contains(annotation.descriptor())) {
                        continue;
                    }
                    InjectionAnnotationParser parser = parsers.get(annotation.descriptor());
                    if (parser == null) {
                        rejections.add(refuseUnmapped(scan.className(), annotation, "方法级"));
                    } else {
                        AnnotationParse parsed = parser.parse(context, annotation.elements());
                        plans.addAll(parsed.plans());
                        rejections.addAll(parsed.rejections());
                    }
                }
            }
        }

        if (plans.isEmpty() && !rejections.isEmpty()) {
            return new InjectionPlanResult.Rejected(sortedRejections(rejections));
        }
        return new InjectionPlanResult.Accepted(sortedPlans(plans), sortedRejections(rejections));
    }

    /**
     * 这个注解是不是一条注入声明。
     *
     * <p>注入层只对注入声明负责：{@code @Shadow}、{@code @Unique}、{@code @Final}、{@code @Mutable}
     * 与外部注解（例如 {@code @Nullable}）都是声明或元数据，不是"往宿主里插入/替换什么"，
     * 把它们判成未映射的注入注解会让每个真实 Mixin 类都被整类拒绝。
     *
     * <p>判据取自命名空间而不是注解名单：injection 包里、去掉 {@link #INJECTION_HELPERS} 之后剩下的
     * 一律是注入声明（包括本层还不支持的 {@code @ModifyConstant}、{@code @WrapOperation} 等），
     * 它们必须被显式拒绝，不能被当成"不认识就跳过"。{@code @Overwrite} 与 {@code gen} 包同类。
     */
    static boolean isInjectionDeclaration(String descriptor) {
        if (OVERWRITE_DESCRIPTOR.equals(descriptor)) {
            return true;
        }
        if (descriptor.startsWith(GEN_NAMESPACE)) {
            return true;
        }
        return descriptor.startsWith(INJECTION_NAMESPACE) && !INJECTION_HELPERS.contains(descriptor);
    }

    private static InjectionRejection refuseUnmapped(
            String mixinClass, MixinScanner.Annotated annotation, String level) {
        return new InjectionRejection(
                InjectionRejectionCode.UNMAPPED_ANNOTATION,
                mixinClass,
                annotation.location(),
                "v1 未映射的" + level + "注入注解 " + simpleName(annotation.descriptor()));
    }

    private static InjectionPlanResult refuseUnreadableClass(RuntimeException malformed) {
        return new InjectionPlanResult.Rejected(List.of(new InjectionRejection(
                InjectionRejectionCode.UNREADABLE_CLASS,
                "<unreadable>",
                "<class>",
                "class 字节码无法解析: " + malformed.getMessage())));
    }

    private static List<InjectionPlan> sortedPlans(List<InjectionPlan> plans) {
        List<InjectionPlan> sorted = new ArrayList<>(plans);
        sorted.sort(Comparator.comparing(InjectionPlan::targetClass)
                .thenComparing(InjectionPlan::targetMethod)
                .thenComparing(InjectionPlan::targetDescriptor)
                .thenComparing(plan -> plan.kind().name())
                .thenComparing(InjectionPlan::handler)
                .thenComparing(plan -> plan.at().map(InjectionPoint::describe).orElse("")));
        return List.copyOf(sorted);
    }

    private static List<InjectionRejection> sortedRejections(List<InjectionRejection> rejections) {
        List<InjectionRejection> sorted = new ArrayList<>(rejections);
        sorted.sort(Comparator.comparing((InjectionRejection rejection) -> rejection.code().name())
                .thenComparing(InjectionRejection::declaration)
                .thenComparing(InjectionRejection::reason));
        return List.copyOf(sorted);
    }

    private static String simpleName(String annotationDescriptor) {
        String payload = annotationDescriptor.substring(1, annotationDescriptor.length() - 1);
        return "@" + payload.substring(payload.lastIndexOf('/') + 1);
    }
}
