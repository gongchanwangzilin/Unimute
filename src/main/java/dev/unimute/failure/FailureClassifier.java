package dev.unimute.failure;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 失败三分法的可判定判定器。
 *
 * <p>判定顺序固定，且每一步都要求**特定形态的证明**；证明不足时不猜，直接落到默认拒绝分支：
 *
 * <ol>
 *   <li>{@link Attribution.LoaderInternal} 且可脱离任何模组复现 → LOADER_DEFECT</li>
 *   <li>{@link Attribution.SingleModArtifact} 且能定位到制品内部 → MOD_DEFECT</li>
 *   <li>{@link Attribution.ConflictWitness} 且见证合法（≥2 个互不相同的模组、各自单独通过）→ MOD_CONFLICT</li>
 *   <li>其余全部 → LOADER_DEFECT（{@value #CODE_ATTRIBUTION_UNPROVEN}），residual=true</li>
 * </ol>
 *
 * <p>第四步保证“模组间冲突”不会被当作兜底标签：声称冲突却拿不出单元素通过的见证，
 * 责任回到加载器自己。
 */
public final class FailureClassifier {

    public static final String CODE_ATTRIBUTION_UNPROVEN = "ATTRIBUTION_UNPROVEN";
    private static final String RESIDUAL_CLAUSE = "CLS-004";
    private static final String RESIDUAL_COMPONENT = "failure-classifier";

    private FailureClassifier() {}

    /**
     * 待定责的拒绝事件。
     *
     * @param code        稳定的失败码，例如 MIXIN_TARGET_UNRESOLVED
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

    public static LoadRefusal classify(Draft draft) {
        Attribution attribution = draft.attribution();
        if (isDecisive(attribution)) {
            return new LoadRefusal(draft.code(), draft.subject(), draft.clause(), draft.detail(), attribution, false);
        }
        return residual(draft);
    }

    /** 证据是否足以定责；不足以定责的一律走 residual 分支。 */
    private static boolean isDecisive(Attribution attribution) {
        if (attribution instanceof Attribution.LoaderInternal internal) {
            return internal.reproducibleWithoutAnyMod()
                    && !internal.loaderComponent().isBlank()
                    && !internal.invariant().isBlank();
        }
        if (attribution instanceof Attribution.SingleModArtifact artifact) {
            return !artifact.modId().isBlank()
                    && !artifact.platformSpec().isBlank()
                    && !artifact.locationsInModArtifact().isEmpty();
        }
        if (attribution instanceof Attribution.ConflictWitness witness) {
            return isValidConflictWitness(witness);
        }
        throw new IllegalStateException("未覆盖的归因证据类型: " + attribution.getClass().getName());
    }

    private static boolean isValidConflictWitness(Attribution.ConflictWitness witness) {
        List<String> set = witness.minimalConflictSet();
        if (set.size() < 2) {
            return false;
        }
        Set<String> distinct = new LinkedHashSet<>(set);
        if (distinct.size() != set.size()) {
            return false;
        }
        Map<String, Boolean> singleton = witness.singletonVerdicts();
        for (String member : distinct) {
            if (!Boolean.TRUE.equals(singleton.get(member))) {
                return false;
            }
        }
        return true;
    }

    /**
     * 默认拒绝：证据不足时责任归加载器，并显式标注 residual，便于审计统计“无证据定责”的发生率。
     */
    private static LoadRefusal residual(Draft draft) {
        String reason = explainWhyNotDecisive(draft.attribution());
        String detail = draft.detail() + "；归因证据不足（" + reason + "），按 CLS-004 默认拒绝并归为加载器缺陷";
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

    private static String explainWhyNotDecisive(Attribution attribution) {
        if (attribution instanceof Attribution.LoaderInternal internal) {
            return internal.reproducibleWithoutAnyMod() ? "加载器不变量描述不完整" : "无法脱离模组语义复现该失败";
        }
        if (attribution instanceof Attribution.SingleModArtifact artifact) {
            return "单制品缺陷未给出制品内部的定位（platformSpec=" + artifact.platformSpec() + "）";
        }
        if (attribution instanceof Attribution.ConflictWitness witness) {
            return "冲突见证不完整：需要 ≥2 个互不相同的模组且各自单独通过，实际 minimalConflictSet="
                    + witness.minimalConflictSet()
                    + " singletonVerdicts="
                    + witness.singletonVerdicts();
        }
        throw new IllegalStateException("未覆盖的归因证据类型: " + attribution.getClass().getName());
    }
}
