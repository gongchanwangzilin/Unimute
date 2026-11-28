package dev.unimute.inject.arg;

import java.util.List;
import java.util.Objects;

/**
 * 解析一个 Mixin 类里实参族注解的结果：要么携带全部计划，要么携带全部拒绝记录。
 *
 * <p>与既有 {@link dev.unimute.inject.InjectionPlanResult} 同一条纪律：类里只要有一条拒绝就<b>不</b>携带计划
 * （AGENTS.md 第 5 条：转换要么完整要么拒绝），调用方无法挑着用。
 */
public sealed interface ArgParseResult {

    /** 全部注解都翻成了计划；空列表表示这个类没有本模块负责的注解（不是失败）。 */
    record Accepted(List<ArgPlan> plans) implements ArgParseResult {
        public Accepted {
            plans = List.copyOf(Objects.requireNonNull(plans, "argParseResult.plans"));
        }
    }

    /** 至少一条注解没有被映射；不携带任何计划。 */
    record Rejected(List<ArgRefusal> refusals) implements ArgParseResult {
        public Rejected {
            refusals = List.copyOf(Objects.requireNonNull(refusals, "argParseResult.refusals"));
            if (refusals.isEmpty()) {
                throw new IllegalArgumentException("Rejected 必须至少携带一条拒绝");
            }
        }
    }
}
