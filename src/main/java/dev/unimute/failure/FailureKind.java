package dev.unimute.failure;

/**
 * 失败三分法。三个标签的责任方互斥，判定规则见 {@link FailureClassifier}。
 */
public enum FailureKind {
    /** 加载器自身缺陷：与具体模组语义无关即可复现的失败。 */
    LOADER_DEFECT,
    /** 单个模组自身缺陷：缺陷位置在该模组制品内部，违反已发布的平台规范。 */
    MOD_DEFECT,
    /** 模组间真实冲突：任一参与方单独存在时均通过，组合后失败。 */
    MOD_CONFLICT
}
