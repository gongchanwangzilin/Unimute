package dev.unimute.inject;

import java.util.List;

/**
 * 单个注解的解析结果：它可以同时带出成立的计划与拒绝记录。
 *
 * <p>同一个注解可以写多个选择器（{@code method = {"a()V", "b"}}），所以"一条计划、一条拒绝"是正常形态；
 * 类级整体是否成立由 {@link InjectionPlanParser} 汇总判定（任何一条拒绝都让整类拒绝）。
 */
record AnnotationParse(List<InjectionPlan> plans, List<InjectionRejection> rejections) {

    AnnotationParse {
        plans = List.copyOf(plans);
        rejections = List.copyOf(rejections);
    }

    static AnnotationParse of(List<InjectionPlan> plans) {
        return new AnnotationParse(plans, List.of());
    }

    static AnnotationParse refused(List<InjectionRejection> rejections) {
        return new AnnotationParse(List.of(), rejections);
    }
}
