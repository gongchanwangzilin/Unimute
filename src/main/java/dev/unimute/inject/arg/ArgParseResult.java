package dev.unimute.inject.arg;

import java.util.List;
import java.util.Objects;

/**
 * 解析一个 Mixin 类里实参族注解的结果：要么携带全部计划，要么携带全部拒绝记录。
 *
 * <p>与既有 {@link dev.unimute.inject.InjectionPlanResult} 同一条纪律：类里只要有一条拒绝就<b>不</b>携带计划
 * （AGENTS.md 第 5 条：转换要么完整要么拒绝），调用方无法挑着用。
 *
 * <p>缺口（{@link ArgGap}）不是拒绝：形态合法而骨架没实现的声明只有它自己缺席，同一类的其它声明照常
 * 产生计划。这符合「能力缺口默认继续加载、但必须留痕」——留痕就在 {@link Accepted#gaps()}。
 */
public sealed interface ArgParseResult {

    /**
     * 承载成功的计划，外加本次放弃的声明。
     *
     * @param plans 全部翻成计划的注解；空列表表示这个类没有本模块负责的注解（不是失败）
     * @param gaps  形态合法但骨架没承载、因而没有注入的声明；空列表表示一条都没放弃
     */
    record Accepted(List<ArgPlan> plans, List<ArgGap> gaps) implements ArgParseResult {
        public Accepted {
            plans = List.copyOf(Objects.requireNonNull(plans, "argParseResult.plans"));
            gaps = List.copyOf(Objects.requireNonNull(gaps, "argParseResult.gaps"));
        }

        /** 没有任何缺口时的便捷构造。 */
        public Accepted(List<ArgPlan> plans) {
            this(plans, List.of());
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
