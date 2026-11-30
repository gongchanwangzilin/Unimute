package dev.unimute.inject;

import java.util.List;

/**
 * 单个注解的解析结果：它可以同时带出成立的计划、拒绝记录与缺口。
 *
 * <p>同一个注解可以写多个选择器（{@code method = {"a()V", "b"}}），所以"一条计划、一条拒绝"是正常形态；
 * 类级整体是否成立由 {@link InjectionPlanParser} 汇总判定（任何一条拒绝都让整类拒绝）。
 *
 * <p>缺口（{@link SelectorGap}）既不是计划也不是拒绝：形态合法、我们没承载，这条声明缺席而整类照常成立。
 * 把它折进拒绝会让整类不成立，折进计划会让台账写「做了」——两种都比不记更贵。
 */
record AnnotationParse(
        List<InjectionPlan> plans, List<InjectionRejection> rejections, List<SelectorGap> gaps) {

    AnnotationParse {
        plans = List.copyOf(plans);
        rejections = List.copyOf(rejections);
        gaps = List.copyOf(gaps);
    }

    /** 没有缺口的常见形态。 */
    AnnotationParse(List<InjectionPlan> plans, List<InjectionRejection> rejections) {
        this(plans, rejections, List.of());
    }

    static AnnotationParse of(List<InjectionPlan> plans) {
        return new AnnotationParse(plans, List.of(), List.of());
    }

    static AnnotationParse refused(List<InjectionRejection> rejections) {
        return new AnnotationParse(List.of(), rejections, List.of());
    }
}
