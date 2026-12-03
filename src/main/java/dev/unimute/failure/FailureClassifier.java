package dev.unimute.failure;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 失败三分法的可判定判定器。
 *
 * <p>判定顺序固定，且每一步都要求**特定形态的证明**；证明不足时不猜，直接落到默认拒绝分支：
 *
 * <ol>
 *   <li>{@link Attribution.LoaderInternal} 且可脱离任何模组复现、组件与不变量可复述 → LOADER_DEFECT</li>
 *   <li>{@link Attribution.SingleModArtifact} 且能定位到制品内部 → MOD_DEFECT</li>
 *   <li>{@link Attribution.ConflictWitness} 且见证合法（≥2 个互不相同的模组、各自单独通过）→ MOD_CONFLICT</li>
 *   <li>其余全部 → LOADER_DEFECT（{@value #CODE_ATTRIBUTION_UNPROVEN}），residual=true，
 *       并由 {@link ResidualReason} 判出缺的是哪一种证明</li>
 * </ol>
 *
 * <p>第四步保证"模组间冲突"不会被当作兜底标签：声称冲突却拿不出单元素通过的见证，
 * 责任回到加载器自己。{@link #classify(Draft)} 只给出结论，
 * {@link #classifyDetailed(Draft)} 额外给出残余原因，便于审计统计"无证据定责"的具体形态。
 */
public final class FailureClassifier {

    public static final String CODE_ATTRIBUTION_UNPROVEN = "ATTRIBUTION_UNPROVEN";
    private static final String RESIDUAL_CLAUSE = "CLS-004";
    private static final String RESIDUAL_COMPONENT = "failure-classifier";

    private FailureClassifier() {}

    /**
     * 待定责的拒绝事件。
     *
     * @param code        稳定的失败码，例如 MIXIN_TARGET_MEMBER_UNRESOLVED
     * @param subject     受影响对象：模组标识或加载器组件名
     * @param clause      失败所违反的契约条款
     * @param detail      具体失败描述
     * @param attribution 手上的归因证据
     */
    public record Draft(String code, String subject, String clause, String detail, Attribution attribution) {
        public Draft {
            requireNonBlank(code, "code");
            requireNonBlank(subject, "subject");
            requireNonBlank(clause, "clause");
            requireNonBlank(detail, "detail");
            if (attribution == null) {
                throw new IllegalArgumentException("定责必须携带归因证据，不允许无证据的 Draft: " + code);
            }
        }

        private static void requireNonBlank(String value, String field) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("Draft 字段不得为空: " + field);
            }
        }
    }

    /**
     * 一次定责的完整结果：结论 + 残余原因槽位。
     *
     * <p>构造即校验两者互相一致，避免出现"标了 residual 却说不清原因"或
     * "没标 residual 却挂着原因"的自相矛盾记录（CLS-004 的审计前提）。
     *
     * @param refusal 拒绝记录
     * @param reason  证据不足时缺的是哪一种证明；足以定责时为 {@link Optional#empty()}
     */
    public record Classification(LoadRefusal refusal, Optional<ResidualReason> reason) {
        public Classification {
            if (refusal == null) {
                throw new IllegalArgumentException("定责结果必须携带拒绝记录");
            }
            if (reason == null) {
                throw new IllegalArgumentException("定责结果必须携带残余原因槽位，足以定责时用 Optional.empty()");
            }
            if (refusal.residualAttribution() != reason.isPresent()) {
                throw new IllegalArgumentException("残余标注与残余原因不一致: residualAttribution="
                        + refusal.residualAttribution()
                        + " reason="
                        + reason);
            }
        }

        /** 证据是否足以定责；与 {@code !refusal.residualAttribution()} 等价。 */
        public boolean decisive() {
            return reason.isEmpty();
        }
    }

    public static LoadRefusal classify(Draft draft) {
        return classifyDetailed(draft).refusal();
    }

    /**
     * 判定并给出残余原因。判定顺序与 {@link #classify} 完全一致：先按证据形态尝试定责，
     * 定不了责时再按 {@link ResidualReason} 逐条判出缺失项，因此结论不变、只是多一个原因。
     */
    public static Classification classifyDetailed(Draft draft) {
        Optional<ResidualReason> reason = residualReasonOf(draft.attribution());
        if (reason.isEmpty()) {
            return new Classification(
                    new LoadRefusal(
                            draft.code(), draft.subject(), draft.clause(), draft.detail(), draft.attribution(), false),
                    Optional.empty());
        }
        return new Classification(residual(draft, reason.get()), reason);
    }

    /**
     * 归属的唯一来源：由产出点手上的 {@link Attribution} 算出「这一条算谁的」。
     *
     * <p>为什么收在这里：{@link CodeLabels} 那张「码 → 单一 owner」的表把同一个码的两档
     * （素材不全=我方债、六档真落空=模组）压成一档，填哪一档都有一半是假话。真归属只有产出点知道，
     * 所以码表不再自己折一份，{@link CodeLabels.Label#owner()} 空着的那几档一律走这里。
     *
     * <p>折法与 {@link #classifyDetailed} 同一条：残余原因先判（{@link ResidualReason} 有任何一项成立
     * 即 `LOADER_DEBT`），其余按 {@link Attribution#kind()} 一一对应。
     *
     * @throws NullPointerException {@code attribution} 为 null——那是调用方漏传，不是「没有归属」
     */
    public static Optional<CodeLabels.Owner> ownerOf(Attribution attribution) {
        if (attribution == null) {
            throw new NullPointerException("归属判定必须拿到 attribution：调用方漏传，不是「没有归属」");
        }
        if (residualReasonOf(attribution).isPresent()) {
            return Optional.of(CodeLabels.Owner.LOADER_DEBT);
        }
        return switch (attribution.kind()) {
            case LOADER_DEFECT -> Optional.of(CodeLabels.Owner.LOADER_DEFECT);
            case MOD_DEFECT -> Optional.of(CodeLabels.Owner.MOD_DEFECT);
            case MOD_CONFLICT -> Optional.of(CodeLabels.Owner.MOD_CONFLICT);
        };
    }

    /**
     * 证据不足以定责时报出缺失的证明；返回空表示该证据形态足以定责。
     *
     * <p>同一个 Draft 可能同时缺多项证明，此时按"最根本的一项"报出：先能不能复现，
     * 再描述是否完整，最后才看集合见证。原因互斥、判定顺序固定，因此结果与遍历顺序无关。
     */
    private static Optional<ResidualReason> residualReasonOf(Attribution attribution) {
        if (attribution instanceof Attribution.LoaderInternal internal) {
            if (!internal.reproducibleWithoutAnyMod()) {
                return Optional.of(ResidualReason.NOT_REPRODUCIBLE);
            }
            if (internal.loaderComponent().isBlank() || internal.invariant().isBlank()) {
                return Optional.of(ResidualReason.INVARIANT_INCOMPLETE);
            }
            return Optional.empty();
        }
        if (attribution instanceof Attribution.SingleModArtifact artifact) {
            if (artifact.modId().isBlank() || artifact.platformSpec().isBlank()) {
                return Optional.of(ResidualReason.ARTIFACT_IDENTITY_INCOMPLETE);
            }
            if (artifact.locationsInModArtifact().isEmpty()) {
                return Optional.of(ResidualReason.MISSING_ARTIFACT_LOCATION);
            }
            return Optional.empty();
        }
        if (attribution instanceof Attribution.ConflictWitness witness) {
            List<String> set = witness.minimalConflictSet();
            Set<String> distinct = new LinkedHashSet<>(set);
            if (set.size() < 2 || distinct.size() != set.size()) {
                return Optional.of(ResidualReason.CONFLICT_SET_TOO_SMALL);
            }
            Map<String, Boolean> singleton = witness.singletonVerdicts();
            for (String member : distinct) {
                if (!Boolean.TRUE.equals(singleton.get(member))) {
                    return Optional.of(ResidualReason.CONFLICT_SINGLETON_NOT_PASSING);
                }
            }
            return Optional.empty();
        }
        throw new IllegalStateException("未覆盖的归因证据类型: " + attribution.getClass().getName());
    }

    /**
     * 默认拒绝：证据不足时责任归加载器，并显式标注 residual，便于审计统计"无证据定责"的发生率。
     * 拒绝理由里写出 {@link ResidualReason} 的名字与实测证据，原失败码与条款随文保留。
     */
    private static LoadRefusal residual(Draft draft, ResidualReason reason) {
        String detail = draft.detail()
                + "；归因证据不足，残余原因 "
                + reason.name()
                + "（"
                + reason.description()
                + "）；实测证据："
                + describeEvidence(draft.attribution())
                + "；按 CLS-004 默认拒绝并归为加载器缺陷";
        return new LoadRefusal(
                CODE_ATTRIBUTION_UNPROVEN,
                RESIDUAL_COMPONENT,
                RESIDUAL_CLAUSE,
                detail,
                new Attribution.LoaderInternal(
                        RESIDUAL_COMPONENT,
                        "每次拒绝都必须携带完整归因证明（原始失败码 " + draft.code() + " / 条款 " + draft.clause() + "）",
                        true),
                true);
    }

    /** 把触发残余分支的证据原样写进拒绝理由，审计者不必回读调用点就能核对判定。 */
    private static String describeEvidence(Attribution attribution) {
        if (attribution instanceof Attribution.LoaderInternal internal) {
            return "loaderComponent="
                    + internal.loaderComponent()
                    + " invariant="
                    + internal.invariant()
                    + " reproducibleWithoutAnyMod="
                    + internal.reproducibleWithoutAnyMod();
        }
        if (attribution instanceof Attribution.SingleModArtifact artifact) {
            return "modId="
                    + artifact.modId()
                    + " platformSpec="
                    + artifact.platformSpec()
                    + " locationsInModArtifact="
                    + artifact.locationsInModArtifact();
        }
        if (attribution instanceof Attribution.ConflictWitness witness) {
            return "minimalConflictSet="
                    + witness.minimalConflictSet()
                    + " 去重后成员="
                    + new LinkedHashSet<>(witness.minimalConflictSet())
                    + " singletonVerdicts="
                    + witness.singletonVerdicts();
        }
        throw new IllegalStateException("未覆盖的归因证据类型: " + attribution.getClass().getName());
    }
}
