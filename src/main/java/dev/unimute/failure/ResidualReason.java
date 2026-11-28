package dev.unimute.failure;

/**
 * 残余分支（归因证据不足）的**可判定原因**。
 *
 * <p>第一轮把"证据不足"笼统记成 {@code residualAttribution=true}，审计时只能看到"没定责"，
 * 看不到缺的是哪一种证明。每个常量对应 {@link Attribution} 某一种证据形态上的一处具体缺失，
 * 判定条件写在常量注释里，由 {@link FailureClassifier#classifyDetailed} 逐条判定。
 *
 * <p>原因只细化审计粒度，**不改变归因结论**：残余分支的结论一律是
 * {@link FailureKind#LOADER_DEFECT} + {@code ATTRIBUTION_UNPROVEN} + {@code CLS-004}（CLS-004）。
 */
public enum ResidualReason {

    /** 单制品证据声称缺陷在制品内部，却没给出制品内部的定位（{@code locationsInModArtifact} 为空）。 */
    MISSING_ARTIFACT_LOCATION("单制品缺陷未给出制品内部的定位，缺陷位置无法落到该制品内"),

    /** 单制品证据连模组标识或平台规范标识都没给出，无从确定被违反的是哪条规范。 */
    ARTIFACT_IDENTITY_INCOMPLETE("单制品证据缺少模组标识或平台规范标识，无法确定被违反的规范"),

    /** 加载器不变量不能脱离模组语义复现，因此无法证明失败与任何模组无关。 */
    NOT_REPRODUCIBLE("加载器不变量无法脱离任何模组语义复现，不能证明该失败与模组无关"),

    /** 组件名或不变量为空：命题无法复述，也就无法被独立复现。 */
    INVARIANT_INCOMPLETE("加载器组件名或被破坏的不变量为空，不变量无法复述"),

    /** 冲突集少于两个互不相同的模组：单模组集合构不成模组间冲突，重复成员说明集合没去重。 */
    CONFLICT_SET_TOO_SMALL("冲突集不足 2 个互不相同的模组，或集合中存在重复成员"),

    /** 最小见证不成立：有成员单独存在时并不通过，或缺少该成员的单独判定。 */
    CONFLICT_SINGLETON_NOT_PASSING("冲突集中存在单独不通过或缺席单独判定的成员，最小见证不成立");

    private final String description;

    ResidualReason(String description) {
        this.description = description;
    }

    /** 供拒绝理由与审计日志复述的一句话原因，与枚举名一起写入拒绝理由。 */
    public String description() {
        return description;
    }
}
