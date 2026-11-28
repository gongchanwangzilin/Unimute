package dev.unimute.preflight;

import dev.unimute.failure.Attribution;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Mixin 预检：把已转换的中间表示逐个注入点对着宿主的插槽注册表解析，并在多个模组间做冲突判定。
 *
 * <p>两条可判定规则：
 * <ol>
 *   <li><b>目标缺失 ⇒ LOADER_DEFECT</b>（CLS-005）。插槽由我们定义；解析不到说明我们的插槽代数不完备，
 *       责任在加载器，绝不“跳过这个注入点继续跑”。拒绝记录直接消费注册表给出的具体失败码与证据
 *       （类缺失 / 成员缺失 / 描述符不一致 / 范围限制 / 继承能力缺口），再补上模组标识与声明位置，
 *       不再用笼统码把原因压平。</li>
 *   <li><b>冲突 ⇒ 必须给出见证</b>：同一 (targetClass, member) 被 ≥2 个模组以排他策略
 *       （{@link UmIr.InjectionStrategy#OVERWRITE}）占用，且每个模组单独存在时预检通过。
 *       见证由本类实际重算得到，不允许调用方声称。</li>
 * </ol>
 */
public final class MixinPreflight {

    private static final Set<UmIr.InjectionStrategy> EXCLUSIVE_STRATEGIES = Set.of(UmIr.InjectionStrategy.OVERWRITE);

    /** 一个模组对一个插槽的占用声明，用于后续静态计划。 */
    public record SlotClaim(
            String modId, String targetClass, String member, UmIr.InjectionStrategy strategy, UmIr.Origin origin) {}

    /** 确定性静态计划：插槽键 → 按 modId 排序的占用声明。 */
    public record Plan(Map<String, List<SlotClaim>> bySlot) {
        public Plan {
            bySlot = Map.copyOf(bySlot);
        }
    }

    public sealed interface Result {
        record Accepted(Plan plan) implements Result {}

        /** 拒绝时返回全部拒绝记录（按确定顺序），而不是只返回第一条。 */
        record Refused(List<LoadRefusal> refusals) implements Result {}
    }

    public Result check(List<UmIr.Mod> mods, InjectionTargetRegistry registry) {
        List<UmIr.Mod> ordered = new ArrayList<>(mods);
        ordered.sort(Comparator.comparing(mod -> mod.mod().id()));

        List<LoadRefusal> refusals = new ArrayList<>();
        for (UmIr.Mod mod : ordered) {
            collectUnresolvedTargets(mod, registry, refusals);
        }
        refusals.sort(Comparator.comparing(LoadRefusal::code).thenComparing(LoadRefusal::subject));
        if (!refusals.isEmpty()) {
            return new Result.Refused(List.copyOf(refusals));
        }

        List<LoadRefusal> conflicts = detectConflicts(ordered, registry);
        conflicts.sort(Comparator.comparing(LoadRefusal::detail));
        if (!conflicts.isEmpty()) {
            return new Result.Refused(List.copyOf(conflicts));
        }
        return new Result.Accepted(buildPlan(ordered));
    }

    private void collectUnresolvedTargets(UmIr.Mod mod, InjectionTargetRegistry registry, List<LoadRefusal> sink) {
        for (UmIr.MixinConfig config : mod.mixins()) {
            for (UmIr.MixinClass mixinClass : config.mixins()) {
                for (UmIr.InjectionTarget target : mixinClass.injectionTargets()) {
                    InjectionTargetRegistry.Resolution resolution =
                            registry.resolve(target.targetClass(), target.member());
                    if (resolution instanceof InjectionTargetRegistry.Resolution.Unresolved unresolved) {
                        sink.add(Refusals.refuse(new FailureClassifier.Draft(
                                unresolved.refusal().code(),
                                mod.mod().id(),
                                unresolved.refusal().clause(),
                                unresolved.refusal().detail()
                                        + "；目标 " + target.targetClass() + "#" + target.member()
                                        + " 声明于 " + target.origin().path() + " " + target.origin().pointer()
                                        + "，策略 " + target.strategy(),
                                unresolved.refusal().attribution())));
                    }
                }
            }
        }
    }

    private List<LoadRefusal> detectConflicts(List<UmIr.Mod> mods, InjectionTargetRegistry registry) {
        Map<String, List<SlotClaim>> claims = buildPlan(mods).bySlot();
        List<LoadRefusal> refusals = new ArrayList<>();
        for (Map.Entry<String, List<SlotClaim>> slot : new TreeMap<>(claims).entrySet()) {
            List<SlotClaim> exclusive = slot.getValue().stream()
                    .filter(claim -> EXCLUSIVE_STRATEGIES.contains(claim.strategy()))
                    .toList();
            Set<String> contenders = new TreeSet<>();
            for (SlotClaim claim : exclusive) {
                contenders.add(claim.modId());
            }
            if (contenders.size() < 2) {
                continue;
            }
            List<String> minimalSet = List.copyOf(contenders);
            if (!eachPassesAlone(minimalSet, mods, registry)) {
                continue;
            }
            Map<String, Boolean> singletonVerdicts = new LinkedHashMap<>();
            for (String modId : minimalSet) {
                singletonVerdicts.put(modId, true);
            }
            refusals.add(Refusals.refuse(new FailureClassifier.Draft(
                    "MIXIN_SLOT_EXCLUSIVE_CONFLICT",
                    String.join(",", minimalSet),
                    "CLS-001",
                    "插槽 " + slot.getKey() + " 被多个模组以排他策略 OVERWRITE 占用: " + minimalSet
                            + "；每个模组单独存在时预检通过，组合后不可同时生效",
                    new Attribution.ConflictWitness(minimalSet, singletonVerdicts))));
        }
        return refusals;
    }

    /** 独立重算每个单元素子集：这是冲突见证成立的前提。 */
    private boolean eachPassesAlone(List<String> modIds, List<UmIr.Mod> mods, InjectionTargetRegistry registry) {
        for (String modId : modIds) {
            List<UmIr.Mod> alone = mods.stream().filter(mod -> mod.mod().id().equals(modId)).toList();
            List<LoadRefusal> unresolved = new ArrayList<>();
            for (UmIr.Mod mod : alone) {
                collectUnresolvedTargets(mod, registry, unresolved);
            }
            if (!unresolved.isEmpty()) {
                return false;
            }
            Map<String, List<SlotClaim>> ownClaims = buildPlan(alone).bySlot();
            for (List<SlotClaim> slotClaims : ownClaims.values()) {
                Set<String> ownContenders = new TreeSet<>();
                for (SlotClaim claim : slotClaims) {
                    if (EXCLUSIVE_STRATEGIES.contains(claim.strategy())) {
                        ownContenders.add(claim.modId());
                    }
                }
                if (ownContenders.size() > 1) {
                    return false;
                }
            }
        }
        return true;
    }

    private Plan buildPlan(List<UmIr.Mod> mods) {
        Map<String, List<SlotClaim>> bySlot = new TreeMap<>();
        for (UmIr.Mod mod : mods) {
            for (UmIr.MixinConfig config : mod.mixins()) {
                for (UmIr.MixinClass mixinClass : config.mixins()) {
                    for (UmIr.InjectionTarget target : mixinClass.injectionTargets()) {
                        String key = target.targetClass() + "#" + target.member();
                        bySlot.computeIfAbsent(key, ignored -> new ArrayList<>())
                                .add(new SlotClaim(
                                        mod.mod().id(),
                                        target.targetClass(),
                                        target.member(),
                                        target.strategy(),
                                        target.origin()));
                    }
                }
            }
        }
        Map<String, List<SlotClaim>> sorted = new LinkedHashMap<>();
        for (Map.Entry<String, List<SlotClaim>> entry : bySlot.entrySet()) {
            List<SlotClaim> claims = new ArrayList<>(entry.getValue());
            claims.sort(Comparator.comparing(SlotClaim::modId)
                    .thenComparing(claim -> claim.strategy().name())
                    .thenComparing(claim -> claim.origin().pointer()));
            sorted.put(entry.getKey(), List.copyOf(claims));
        }
        return new Plan(sorted);
    }
}
