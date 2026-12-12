package dev.unimute.inject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 同一个落点上多条注入的裁定：<b>代码一样 → 一份代码 + 两个名字</b>；<b>代码不一样 → 交给玩家选</b>。
 *
 * <p>这一层只做判断，不改字节、不写文件、也不认识制品（模组身份由装配层补）。三条铁律：
 *
 * <ol>
 *   <li><b>判据只有代码</b>：比的是 {@link LandingPayload} 归一化后的指令序列；注解、类名、方法名、
 *       描述符都不参与。API 不同而代码相同不是冲突——那是双加载器的常态。</li>
 *   <li><b>比不出来是缺陷，不是冲突也不是缺口</b>：返回 {@code Uncomputable}，由调用方按
 *       {@code LOADER_DEFECT} 拒绝。一条算不出等价的判据，等于这个位置从来没有检查过。</li>
 *   <li><b>冲突不许由我们替玩家决定</b>：没有选择就带码停下；有选择就按存活集合跳过败者。</li>
 * </ol>
 *
 * <p>为什么不在这里做「不同部分互不冲突 → 合并」：一条指令只能被替换一次，第二条注入在同一条指令上
 * 找不到可改目标。「相同前缀 + 不同后缀」要真合并，得把两段处理器体合成一段新代码——那是另一项能力
 * （{@code docs/known-gaps.md}）。所以本层只有两条出路。
 */
public final class LandingArbitration {

    /** 一侧：哪个 Mixin 类的哪个处理器，以及那段代码的身份（归一化指令流的摘要）。 */
    public record Side(String mixinClass, String handler, String codeDigest) {

        /** 计划键 {@code mixinClass#handler}：台账与选择落盘共用这一个写法。 */
        public String planKey() {
            return mixinClass + "#" + handler;
        }
    }

    /**
     * 一条真冲突：同一个落点上两段不同的代码。
     *
     * @param fingerprint 落盘键；只由落点键与两侧计划键算出（不含代码字节、不含 modId），
     *                    换编译器或重打包仍认得是同一条冲突，不会重新问玩家
     * @param reason      第一条不同指令的原文，给台账与选择界面用
     */
    public record Conflict(String fingerprint, String landingKey, Side first, Side second, String reason) {}

    /** 「同一段代码的两个名字」：主副本 + 别名。别名不写第二份代码。 */
    public record DualApi(String landingKey, Side primary, List<Side> aliases) {
        public DualApi {
            aliases = List.copyOf(aliases);
        }
    }

    /**
     * 一次分析（发现期）。
     *
     * @param conflicts 要问玩家的冲突；已经落盘选过的不再出现
     * @param dualApis  代码相同、只需一份代码的多名字组
     * @param broken    {@code landingKey → 理由}：比不出来的落点，非空即按加载器缺陷拒绝
     */
    public record Analysis(List<Conflict> conflicts, List<DualApi> dualApis, Map<String, String> broken) {
        public Analysis {
            conflicts = List.copyOf(conflicts);
            dualApis = List.copyOf(dualApis);
            broken = Map.copyOf(broken);
        }

        public boolean clean() {
            return conflicts.isEmpty() && broken.isEmpty();
        }
    }

    /** 一条落点上某条计划的处置。 */
    public sealed interface Outcome permits Single, Alias, Skip, Undecided, Uncomputable {}

    /** 照常变换：落点上只有它一条，或者它就是主副本。 */
    public record Single() implements Outcome {}

    /** 与主副本代码相同：不写第二份代码，名字另行映射到主副本。 */
    public record Alias(Side primary) implements Outcome {}

    /** 真冲突且选择已定：败者不写字节。{@code survivor} 是玩家留下的那一边。 */
    public record Skip(Side survivor) implements Outcome {}

    /** 真冲突而还没有选择：不许猜。 */
    public record Undecided(Conflict conflict) implements Outcome {}

    /** 比不出来：按加载器缺陷拒绝。 */
    public record Uncomputable(String reason) implements Outcome {}

    /** 一条计划在它那个落点上的处置 + 冲突原文（供台账写人话）。 */
    public record Decision(InjectionPlan plan, Outcome outcome, String note, Optional<Conflict> conflict) {
        public Decision {
            conflict = conflict == null ? Optional.empty() : conflict;
        }
    }

    private LandingArbitration() {}

    /**
     * 按落点分组并逐条判定（同一落点内以<b>计划顺序的第一条</b>为主副本，与变换的实际执行顺序一致）。
     *
     * @param ordered  同一宿主类上的计划，已按变换顺序排好
     * @param payloads 计划 → 归一化后的处理器方法体（调用方缓存，同一方法体只读一次）
     * @param chosen   已经定下的选择：落盘键 → 存活侧的计划键
     */
    public static List<Decision> decide(
            List<InjectionPlan> ordered,
            java.util.function.Function<InjectionPlan, LandingPayload.Normalized> payloads,
            Map<String, String> chosen) {
        Map<String, List<InjectionPlan>> byLanding = new TreeMap<>();
        for (InjectionPlan plan : ordered) {
            if (plan.kind() == InjectionKind.REDIRECT) {
                byLanding.computeIfAbsent(landingKey(plan), unused -> new ArrayList<>()).add(plan);
            }
        }
        List<Decision> decisions = new ArrayList<>();
        for (Map.Entry<String, List<InjectionPlan>> entry : byLanding.entrySet()) {
            resolve(entry.getKey(), entry.getValue(), payloads, chosen, decisions);
        }
        return decisions;
    }

    private static void resolve(
            String landingKey,
            List<InjectionPlan> members,
            java.util.function.Function<InjectionPlan, LandingPayload.Normalized> payloads,
            Map<String, String> chosen,
            List<Decision> decisions) {
        InjectionPlan primary = members.get(0);
        if (members.size() == 1) {
            decisions.add(new Decision(primary, new Single(), "", Optional.empty()));
            return;
        }
        // 主副本那一行最后才定：玩家可能选的是后来那一条，那时主副本才是败者——
        // 先记 Single 再补 Skip 会让「被淘汰的那一侧照写」，同一个落点会出现两份互斥的注入。
        LandingArbitration.Side primaryLosesTo = null;
        LandingArbitration.Conflict primaryLosesConflict = null;
        for (InjectionPlan other : members.subList(1, members.size())) {
            LandingPayload.Normalized first = payloads.apply(primary);
            LandingPayload.Normalized second = payloads.apply(other);
            LandingPayload.Verdict verdict = LandingPayload.compare(first, second);
            if (verdict instanceof LandingPayload.Same same) {
                decisions.add(new Decision(other,
                        new Alias(new Side(primary.sourceRef().mixinClass(), primary.handler(), same.codeDigest())),
                        "same-code:" + same.evidence(), Optional.empty()));
                continue;
            }
            if (verdict instanceof LandingPayload.Uncomputable uncomputable) {
                decisions.add(new Decision(other, new Uncomputable(uncomputable.reason()), "", Optional.empty()));
                continue;
            }
            LandingPayload.Different different = (LandingPayload.Different) verdict;
            Conflict conflict = new Conflict(
                    fingerprintOf(landingKey, primary, other),
                    landingKey,
                    new Side(primary.sourceRef().mixinClass(), primary.handler(), digestOf(first)),
                    new Side(other.sourceRef().mixinClass(), other.handler(), digestOf(second)),
                    different.reason());
            String survivor = chosen.get(conflict.fingerprint());
            if (survivor == null) {
                decisions.add(new Decision(other, new Undecided(conflict), "", Optional.of(conflict)));
            } else if (survivor.equals(planKey(other))) {
                decisions.add(new Decision(other, new Single(), "chosen:" + survivor, Optional.of(conflict)));
            } else {
                decisions.add(new Decision(other, new Skip(conflict.first()), "chosen:" + survivor, Optional.of(conflict)));
            }
            if (survivor != null && survivor.equals(planKey(other))) {
                primaryLosesTo = conflict.second();
                primaryLosesConflict = conflict;
            }
        }
        if (primaryLosesTo == null) {
            decisions.add(0, new Decision(primary, new Single(), "", Optional.empty()));
        } else {
            decisions.add(0, new Decision(primary, new Skip(primaryLosesTo), "chosen:" + primaryLosesTo.planKey(),
                    Optional.of(primaryLosesConflict)));
        }
    }

    /** 发现期：把逐计划判定折成「要问谁、谁双持、哪儿比不出来」；已选过的冲突不再问。 */
    public static Analysis collect(List<Decision> decisions, Set<String> decidedFingerprints) {
        Map<String, Conflict> conflicts = new LinkedHashMap<>();
        Map<String, String> broken = new TreeMap<>();
        Map<String, Side> primaries = new TreeMap<>();
        Map<String, List<Side>> aliases = new TreeMap<>();
        Set<String> landingOfPrimary = new TreeSet<>();
        for (Decision decision : decisions) {
            if (decision.outcome() instanceof Uncomputable uncomputable) {
                broken.putIfAbsent(landingKey(decision.plan()), uncomputable.reason());
                continue;
            }
            if (decision.outcome() instanceof Undecided undecided
                    && !decidedFingerprints.contains(undecided.conflict().fingerprint())) {
                conflicts.put(undecided.conflict().fingerprint(), undecided.conflict());
                continue;
            }
            if (decision.outcome() instanceof Alias alias) {
                String key = alias.primary().planKey();
                primaries.putIfAbsent(key, alias.primary());
                aliases.computeIfAbsent(key, unused -> new ArrayList<>())
                        .add(new Side(decision.plan().sourceRef().mixinClass(), decision.plan().handler(), ""));
                landingOfPrimary.add(key + "@" + landingKey(decision.plan()));
            }
        }
        List<DualApi> dualApis = new ArrayList<>();
        primaries.forEach((key, primary) -> {
            List<String> landings = landingOfPrimary.stream()
                    .filter(entry -> entry.startsWith(key + "@"))
                    .map(entry -> entry.substring(key.length() + 1))
                    .toList();
            dualApis.add(new DualApi(landings.isEmpty() ? "" : landings.get(0), primary, aliases.get(key)));
        });
        List<Conflict> sorted = new ArrayList<>(conflicts.values());
        sorted.sort(Comparator.comparing(Conflict::landingKey).thenComparing(Conflict::fingerprint));
        return new Analysis(sorted, dualApis, broken);
    }

    /** 逐计划的索引，变换期按计划查处置用。 */
    public static Map<InjectionPlan, Decision> byPlan(List<Decision> decisions) {
        Map<InjectionPlan, Decision> byPlan = new java.util.LinkedHashMap<>();
        for (Decision decision : decisions) {
            byPlan.put(decision.plan(), decision);
        }
        return byPlan;
    }

    /** 落点身份：与变换期的落点键同一个函数，两处不许各算一份。 */
    static String landingKey(InjectionPlan plan) {
        return InjectionEngine.redirectLandingKey(plan);
    }

    static String planKey(InjectionPlan plan) {
        return plan.sourceRef().mixinClass() + "#" + plan.handler();
    }

    static String fingerprintOf(String landingKey, InjectionPlan first, InjectionPlan second) {
        TreeSet<String> identities = new TreeSet<>();
        identities.add(planKey(first));
        identities.add(planKey(second));
        return LandingPayload.fingerprintOf("INJECTION_LANDING_CONFLICT|" + landingKey, List.copyOf(identities));
    }

    private static String digestOf(LandingPayload.Normalized payload) {
        return payload instanceof LandingPayload.Instructions instructions ? instructions.digest() : "";
    }
}
