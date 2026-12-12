package dev.unimute.plan;

import dev.unimute.failure.Refusals;
import dev.unimute.inject.LandingPayload;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 计划期：**同一个落点上两条注入是不是同一件事**——是就合并成一条，不是就原样留着，算不出来就带码停下。
 *
 * <h2>与 A4 的分工（一条不变式）</h2>
 *
 * <p>{@code PLAN_MERGED} 行只在这里产出；{@code InjectionEngine} 的「一份代码两个名字」行只在注入层产出。
 * 两行码不同、读取方不同：这里回答「注入清单要不要收缩成一条」，那里回答「改写时两条落点怎么处置」。
 * 判据同源（都调 {@link LandingPayload#compare}），**入口各异**，不许让同一判定出现两个出口。
 *
 * <h2>三档，各自一条判据</h2>
 *
 * <ol>
 *   <li><b>代码相同</b> → 合并成一条，台账写「合并自 X 与 Y」；</li>
 *   <li><b>代码不同</b> → **不合并、原样留着**：两条不同注入的处置（交给玩家选）不归计划期，那是 A4 的事；</li>
 *   <li><b>算不出来</b> → {@link Refusals#PLAN_INJECTION_INCOMPARABLE}（{@code LOADER_DEFECT} 一侧）：
 *       比较器缺可比数据是我们的能力边界，既不许当成等价合并，也不许当成冲突转给玩家。</li>
 * </ol>
 *
 * <h2>合并结果必须被下游消费</h2>
 *
 * <p>{@link Outcome#survivors()} 才是交付物：下游按它重建注入清单，条目数由此真的变少
 * （同落点两条 → 一条）。台账只说明「为什么少了一条」，不承担收缩的职责。
 */
public final class InjectionMerge {

    /**
     * 一条注入计划在计划期的可比面。
     *
     * @param landingKey 落点键（宿主类#成员 + 注入点 + slice + ordinal/shift/opcode）
     * @param owner      来源标识（{@code mixinClass#handler}），台账与冲突行里用它点名
     * @param mixinBytes 声明这条注入的 Mixin 类字节码：处理器方法体只能从这里读
     * @param handler    处理器方法 {@code name+descriptor}
     */
    public record Candidate(String landingKey, String owner, byte[] mixinBytes, String handler) {
        public Candidate {
            if (landingKey == null || landingKey.isBlank()) {
                throw new IllegalArgumentException("candidate.landingKey 不得为空");
            }
            if (owner == null || owner.isBlank()) {
                throw new IllegalArgumentException("candidate.owner 不得为空");
            }
            if (handler == null || handler.isBlank()) {
                throw new IllegalArgumentException("candidate.handler 不得为空");
            }
        }
    }

    /** 一条台账行：合并了哪两条。下游按行首聚合，改一次就是一次破坏性变更。 */
    public static final String LEDGER_MERGED = "PLAN_MERGED";

    /** 合并结论。{@code survivors} 是「合并之后还在的候选」，按落点键与来源排序。 */
    public record Outcome(List<Candidate> survivors, List<String> ledger, List<Incomparable> incomparable) {
        public Outcome {
            survivors = List.copyOf(survivors);
            ledger = List.copyOf(ledger);
            incomparable = List.copyOf(incomparable);
        }

        /** 合并掉了几条：0 表示这一批没有等价注入。 */
        public int dropped() {
            return ledger.size();
        }
    }

    /** 算不出来的一条：落点键 + 哪个来源 + 比较器缺了什么 + 码。 */
    public record Incomparable(String landingKey, String owner, String reason) {
        public String code() {
            return Refusals.PLAN_INJECTION_INCOMPARABLE;
        }
    }

    private InjectionMerge() {}

    /**
     * 按落点分组并逐组判等价：同一落点上第一条为主，其余逐条与它比。
     *
     * @param candidates 计划期的注入候选（顺序稳定即可；主是组内第一条）
     */
    public static Outcome merge(List<Candidate> candidates) {
        Map<String, List<Candidate>> byLanding = new LinkedHashMap<>();
        for (Candidate candidate : candidates) {
            byLanding.computeIfAbsent(candidate.landingKey(), unused -> new ArrayList<>()).add(candidate);
        }
        List<Candidate> survivors = new ArrayList<>();
        List<String> ledger = new ArrayList<>();
        List<Incomparable> incomparable = new ArrayList<>();
        for (Map.Entry<String, List<Candidate>> entry : byLanding.entrySet()) {
            List<Candidate> group = entry.getValue();
            Candidate primary = group.get(0);
            survivors.add(primary);
            for (Candidate other : group.subList(1, group.size())) {
                LandingPayload.Verdict verdict = LandingPayload.compare(
                        primary.mixinBytes(), primary.handler(), other.mixinBytes(), other.handler());
                if (verdict instanceof LandingPayload.Same same) {
                    // 合并：后来者不进 survivors——条目数由此真的少一条，台账只说为什么。
                    ledger.add(LEDGER_MERGED + " 合并自 " + primary.owner() + " 与 " + other.owner()
                            + " landing=" + entry.getKey() + " code=" + same.codeDigest()
                            + " evidence=" + same.evidence());
                    continue;
                }
                if (verdict instanceof LandingPayload.Uncomputable uncomputable) {
                    // 算不出来：两条都留着（不合并），但这一批要带码停下——既不当等价也不当冲突。
                    incomparable.add(new Incomparable(entry.getKey(), other.owner(), uncomputable.reason()));
                    survivors.add(other);
                    continue;
                }
                // 不同：原样留着，怎么处置由注入层（A4）决定，计划期不下冲突结论。
                survivors.add(other);
            }
        }
        return new Outcome(survivors, ledger, incomparable);
    }
}
