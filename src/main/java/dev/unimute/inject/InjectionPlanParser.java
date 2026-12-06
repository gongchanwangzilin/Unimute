package dev.unimute.inject;

import dev.unimute.failure.CapabilityGapCodes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

/**
 * 注入计划解析入口：读一个 Mixin 类的字节码，把它的注入注解翻成 {@link InjectionPlan}。
 *
 * <p>这是"注解 → 字节码变换"迁移的骨架：只产出结构化计划，不做任何字节码改写。判定纪律：
 *
 * <ol>
 *   <li><b>不确定就拒绝</b>。本骨架没有声明支持的注解、元素、注入点种类，一律成为带 reason 的
 *       {@link InjectionRejection}，不会出现"看起来支持、实际忽略"的路径。</li>
 *   <li><b>「没实现」与「写坏了」是两种结局，不许并成一个</b>。
 *       <ul>
 *         <li><b>能力缺口</b>（我们没实现的注解、元素、注入点种类，例如 {@code @ModifyArg.index}）：
 *             这一条进 {@link InjectionPlanResult.Accepted#rejections()} 照常记台账，同一类的其余声明
 *             照常落地，装载继续。玩家少一处功能，但看得到一行「我们放弃了什么」。</li>
 *         <li><b>写坏了</b>（解析不了的字节码、自相矛盾的声明，例如同一处 {@code @Overwrite} 声明两次）：
 *             整类 {@link InjectionPlanResult.Rejected}，不携带任何计划（CLS-006）。理由不是「我们不会」，
 *             而是**这个类其余的声明也是照着我们不理解的形状写的**，挑着用等于把不确定性放进运行期。</li>
 *       </ul>
 *       此前这两句各写在两个地方、各说各的话（类注释说「整类拒绝」，{@code Accepted} 的记录注释说
 *       「rejections 同样进台账」），读的人只能二选一；它们说的其实是上面这两种不同的情形。</li>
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

    /** 处理器方法上的 {@code @Group}：它不声明注入，只给一组注入加计数要求。 */
    private static final String GROUP_DESCRIPTOR = "Lorg/spongepowered/asm/mixin/injection/Group;";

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
            INJECTION_NAMESPACE + "Group;",
            INJECTION_NAMESPACE + "Unresolved;");

    private final Map<String, InjectionAnnotationParser> parsers;

    /** 由别的通道承担的注入注解：不解析也不拒绝。 */
    private final Set<String> delegated;

    /** 八个解析器：{@code @Inject}、{@code @Redirect}、{@code @Overwrite}、{@code @ModifyArg}、
     * {@code @ModifyVariable}、{@code @Accessor}、{@code @Invoker}、{@code @ModifyConstant}。 */
    public InjectionPlanParser() {
        this(List.of(
                new InjectParser(),
                new RedirectParser(),
                new OverwriteParser(),
                new ModifyArgParser(),
                new ModifyVariableParser(),
                new AccessorParser(),
                new InvokerParser(),
                new ModifyConstantParser()),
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
        List<SelectorGap> gaps = new ArrayList<>();
        if (scan.hasMixin() && !resolvedTargets.isEmpty()) {
            for (MixinScanner.Handler handler : scan.handlers()) {
                ParseContext context = new ParseContext(
                        scan.className(),
                        handler.name(),
                        handler.descriptor(),
                        resolvedTargets,
                        inventory,
                        translation);
                GroupOutcome group = groupOf(scan, handler, rejections);
                int plansBefore = plans.size();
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
                        gaps.addAll(parsed.gaps());
                    }
                }
                if (group.rejected()) {
                    // 上游 InjectionInfo.parseRequirements 在 setMinRequired/setMaxAllowed 抛异常，
                    // 结果是这个 Mixin 类应用失败——不是「少一条计数要求，其余照旧落地」。
                    plans.subList(plansBefore, plans.size()).clear();
                } else {
                    attachGroup(plans, plansBefore, group.group());
                }
            }
        }

        if (plans.isEmpty() && !rejections.isEmpty()) {
            // 结局只看一件事：这些拒绝**是不是全部**都能记成我们的债。
            //   全是已登记的能力缺口 ⇒ Accepted 并把这些拒绝整条带进台账（模组其余部分照常加载，
            //   少掉的那几处在启动摘要里逐条写着原因）；
            //   只要有一条不是缺口（模组声明不自洽、冲突、依赖不满足）⇒ 整件 Rejected。
            // 之前一律 Rejected：等于把「我们不认识这种写法」记成「模组写错了」，玩家看到的是加载器报错，
            // 而模组作者会说他写的是上游合法写法——两边都输。
            if (allCapabilityGaps(rejections)) {
                return new InjectionPlanResult.Accepted(List.of(), sortedRejections(rejections), sortedGaps(gaps));
            }
            return new InjectionPlanResult.Rejected(sortedRejections(rejections));
        }
        return new InjectionPlanResult.Accepted(sortedPlans(plans), sortedRejections(rejections), sortedGaps(gaps));
    }

    /**
     * 每一条拒绝都登记为能力缺口时才算「全是我们的债」：一条不是，就不能按缺口放行。
     *
     * <p>「是缺口」还要求**这条声明读得懂**（{@link InjectionRejection#asUnreadable()}）：
     * 缺口档的语义是「知道作者要什么、我们做不到」，读不懂的声明落点完全未知，按缺口放行会把
     * 「我们没解释的注入点」写成「少一处功能」，作者与玩家都会被引到错的方向。
     */
    private static boolean allCapabilityGaps(List<InjectionRejection> rejections) {
        for (InjectionRejection rejection : rejections) {
            if (rejection.unreadable() || !CapabilityGapCodes.isCapabilityGap(rejection.code().name())) {
                return false;
            }
        }
        return true;
    }

    /** 缺口按码、目标类、声明、选择器排序：结果与字节码里的声明顺序无关。 */
    private static List<SelectorGap> sortedGaps(List<SelectorGap> gaps) {
        List<SelectorGap> sorted = new ArrayList<>(gaps);
        sorted.sort(Comparator.comparing(SelectorGap::code)
                .thenComparing(SelectorGap::targetClass)
                .thenComparing(SelectorGap::handlerMember)
                .thenComparing(SelectorGap::selector));
        return List.copyOf(sorted);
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

    /**
     * 处理器方法上的 {@code @Group}，按上游 {@code InjectorGroupInfo.Map.parseGroup} 的口径读：
     * {@code name} 为空时用配置缺省 {@code "default"}，{@code min}/{@code max} 未声明是 {@code -1}，
     * 写了 0 或别的负值上游直接抛，这里记 {@code GROUP_CONSTRAINT_INVALID} 并当作没有要求。
     *
     * <p>没有 {@code @Group} 的处理器不属于任何组：上游对它们返回 {@code NO_GROUP}，那张表不进校验循环，
     * 所以「没写 @Group」不是「组名叫默认值的组」。
     */
    private static GroupOutcome groupOf(
            MixinScanner.Scan scan, MixinScanner.Handler handler, List<InjectionRejection> rejections) {
        for (MixinScanner.Annotated annotation : handler.annotations()) {
            if (!GROUP_DESCRIPTOR.equals(annotation.descriptor())) {
                continue;
            }
            String name = annotation.elements().text("name").orElse(InjectionGroup.DEFAULT_NAME);
            int min = groupBound(scan, handler, annotation, "min", rejections);
            int max = groupBound(scan, handler, annotation, "max", rejections);
            if (min == INVALID_BOUND || max == INVALID_BOUND) {
                return new GroupOutcome(Optional.empty(), true);
            }
            return new GroupOutcome(Optional.of(new InjectionGroup(name, min, max)), false);
        }
        return new GroupOutcome(Optional.empty(), false);
    }

    /**
     * 一个处理器上的 {@code @Group} 读取结果。
     *
     * <p>{@code rejected} 与「没有 @Group」必须分开：前者是作者写了个上游会抛的值，这个处理器的注入一条都不许落地；
     * 后者只是不属于任何组。
     */
    private record GroupOutcome(Optional<InjectionGroup> group, boolean rejected) {}

    /** {@code min}/{@code max} 读不成立时的哨兵：与合法的 {@code -1}（未声明）区分开。 */
    private static final int INVALID_BOUND = Integer.MIN_VALUE;

    private static int groupBound(
            MixinScanner.Scan scan,
            MixinScanner.Handler handler,
            MixinScanner.Annotated annotation,
            String element,
            List<InjectionRejection> rejections) {
        Optional<AnnotationValue> raw = annotation.elements().raw(element);
        if (raw.isEmpty()) {
            return InjectionGroup.UNSET;
        }
        OptionalLong value = annotation.elements().number(element);
        if (value.isEmpty()) {
            rejections.add(new InjectionRejection(
                    InjectionRejectionCode.GROUP_CONSTRAINT_INVALID,
                    scan.className(),
                    handler.name() + handler.descriptor(),
                    "@Group 的 " + element + " 元素不是整数（读到的形态是 "
                            + raw.get().getClass().getSimpleName() + "）：上游只接受 int"));
            return INVALID_BOUND;
        }
        long number = value.getAsLong();
        if (number != InjectionGroup.UNSET && (number < 1 || number > Integer.MAX_VALUE)) {
            rejections.add(new InjectionRejection(
                    InjectionRejectionCode.GROUP_CONSTRAINT_INVALID,
                    scan.className(),
                    handler.name() + handler.descriptor(),
                    "@Group 的 " + element + "=" + number
                            + "：上游 InjectorGroupInfo 对 0 与负数直接抛"
                            + "（Cannot set zero or negative value），只把 -1 当作「没声明」"));
            return INVALID_BOUND;
        }
        return (int) number;
    }

    /** 把 {@code @Group} 挂到这条处理器产出的注入器计划上；生成式成员没有这一维，上游也不给它们建组。 */
    private static void attachGroup(List<InjectionPlan> plans, int from, Optional<InjectionGroup> group) {
        // 没声明 @Group 时不做任何事——用 ifPresent 让「无组」这条分支不存在，
        // 而不是「检查为空就提前 return」（SC006：守卫分支直接退出等于把缺席当正常）。
        group.ifPresent(present -> {
            for (int index = from; index < plans.size(); index++) {
                InjectionPlan plan = plans.get(index);
                if (plan.kind().isInjector()) {
                    plans.set(index, plan.withGroup(group));
                }
            }
        });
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
