package dev.unimute.inject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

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
 * </ol>
 *
 * <p>能力边界（每条注解支持到哪一步）见同包 {@code package-info.java}。
 */
public final class InjectionPlanParser {

    private final Map<String, InjectionAnnotationParser> parsers;

    /** 骨架自带的六个解析器：{@code @Inject}、{@code @Redirect}、{@code @Overwrite}、
     * {@code @ModifyArg}、{@code @ModifyVariable}、{@code @Accessor}。 */
    public InjectionPlanParser() {
        this(List.of(
                new InjectParser(),
                new RedirectParser(),
                new OverwriteParser(),
                new ModifyArgParser(),
                new ModifyVariableParser(),
                new AccessorParser()));
    }

    /**
     * 自定义解析器集合，用于测试与逐步替换某类注解的解析。
     *
     * @throws IllegalArgumentException 同一个注解描述符注册了多个解析器
     */
    public InjectionPlanParser(List<InjectionAnnotationParser> registered) {
        Map<String, InjectionAnnotationParser> byDescriptor = new LinkedHashMap<>();
        for (InjectionAnnotationParser parser : registered) {
            InjectionAnnotationParser previous = byDescriptor.put(parser.descriptor(), parser);
            if (previous != null) {
                throw new IllegalArgumentException("同一注解注册了多个解析器: " + parser.descriptor());
            }
        }
        this.parsers = Map.copyOf(byDescriptor);
    }

    /**
     * 解析一个 Mixin 类的字节码。
     *
     * @param classBytes 类文件字节
     * @param inventory  宿主方法清单，用于核对目标成员是否存在
     */
    public InjectionPlanResult parse(byte[] classBytes, TargetMethodInventory inventory) {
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
            rejections.add(refuseUnmapped(scan.className(), annotation, "类级"));
        }
        for (MixinScanner.Annotated annotation : scan.fieldLevel()) {
            rejections.add(refuseUnmapped(scan.className(), annotation, "字段级"));
        }

        List<InjectionPlan> plans = new ArrayList<>();
        if (scan.hasMixin() && !scan.targetClasses().isEmpty()) {
            for (MixinScanner.Handler handler : scan.handlers()) {
                ParseContext context = new ParseContext(
                        scan.className(),
                        handler.name(),
                        handler.descriptor(),
                        scan.targetClasses(),
                        inventory);
                for (MixinScanner.Annotated annotation : handler.annotations()) {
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

        if (!rejections.isEmpty()) {
            return new InjectionPlanResult.Rejected(sortedRejections(rejections));
        }
        return new InjectionPlanResult.Accepted(sortedPlans(plans));
    }

    private static InjectionRejection refuseUnmapped(
            String mixinClass, MixinScanner.Annotated annotation, String level) {
        return new InjectionRejection(
                InjectionRejectionCode.UNMAPPED_ANNOTATION,
                mixinClass,
                annotation.location(),
                "v1 未映射的" + level + "注解 " + simpleName(annotation.descriptor()));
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
