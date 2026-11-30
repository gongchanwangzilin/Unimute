package dev.unimute.inject;

import java.util.List;

/**
 * 一次类级解析的结果：成立的计划，加上没能成立的注解。
 *
 * <p>两件事必须分开：**一条注解没被承载**不等于**整类不产出计划**。曾经的口径是后者——一条计划不支持就把
 * 整份 Mixin 的所有计划一起判失败，报表上只显示"这一条不支持"，实际丢掉的可能是同一份 Mixin 里十几条
 * 本来合法、本来能落地的注入。那是伪装成"拒绝"的静默少做，最难被发现。
 *
 * <p>现在的口径：能成的照常成（{@link Accepted} 同时携带没成的那些记录），一条都没成才是 {@link Rejected}。
 * CLS-006 说的是<b>整次转换</b>不许部分加载，不是"每条计划必须连坐"——没成的那些会被逐条写进台账，
 * 该拒绝的地方一点没少。
 */
public sealed interface InjectionPlanResult {

    /**
     * 至少一条计划成立；计划与拒绝记录都已按固定键排序。
     *
     * @param plans     成立的计划（没有注入注解的类返回空列表）
     * @param rejections 没能成立的那几条注解；它们同样会进台账，不是"被忽略"
     * @param gaps      形态合法、我们没承载、因而没有注入的声明（{@link SelectorGap}）；
     *                  它们进台账记「跳过」，不让整类不成立
     */
    record Accepted(List<InjectionPlan> plans, List<InjectionRejection> rejections, List<SelectorGap> gaps)
            implements InjectionPlanResult {

        public Accepted {
            plans = List.copyOf(plans);
            rejections = List.copyOf(rejections);
            gaps = List.copyOf(gaps);
        }

        /** 没有缺口的常见形态。 */
        public Accepted(List<InjectionPlan> plans, List<InjectionRejection> rejections) {
            this(plans, rejections, List.of());
        }

        /** 全部成立、没有任何没承载的注解。 */
        public Accepted(List<InjectionPlan> plans) {
            this(plans, List.of(), List.of());
        }
    }

    /** 至少一条注解没有被映射；拒绝记录已按固定键排序，且一条计划都不返回。 */
    record Rejected(List<InjectionRejection> rejections) implements InjectionPlanResult {
        public Rejected {
            rejections = List.copyOf(rejections);
            if (rejections.isEmpty()) {
                throw new IllegalArgumentException("Rejected 至少要有一条拒绝记录：否则调用方无从得知失败原因");
            }
        }
    }
}
