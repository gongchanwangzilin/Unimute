package dev.unimute.inject;

import java.util.List;

/**
 * 一次类级解析的结果：要么全部计划成立，要么一条计划都不成立。
 *
 * <p>{@link Rejected} 不携带计划——只要一个类里有一条注解没被映射，整类不产出计划（CLS-006：
 * 转换要么完整要么拒绝）。这样调用方无法"跳过失败的那条继续跑"。
 */
public sealed interface InjectionPlanResult {

    /** 类里全部注入注解都映射成功；计划已按固定键排序（没有注入注解的类返回空列表）。 */
    record Accepted(List<InjectionPlan> plans) implements InjectionPlanResult {
        public Accepted {
            plans = List.copyOf(plans);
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
