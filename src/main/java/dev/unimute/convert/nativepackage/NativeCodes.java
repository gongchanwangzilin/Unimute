package dev.unimute.convert.nativepackage;

/**
 * 原生包校验的码表。
 *
 * <p><b>状态：provisional</b>。这三个码由 IDE 侧先提出（那边标了 {@code provisional: true}），
 * 由加载器侧在本包落地并给出正反用例之后才转正；对外措辞在转正前不变。
 *
 * <p>归因（初判）：原生包是**模组自己（经 IDE）产出的文件**，摘要对不上先按 {@code MOD_DEFECT} 记账；
 * **若后来证明是我们的校验器误判（例如两套实现算不出同一个 digest），改归 {@code LOADER_DEFECT}**。
 */
public final class NativeCodes {

    /** lock 自证链不符（含 lock 缺失、declare/content 摘要不符、payload 摘要不符、sidecar 不符或缺失）。 */
    public static final String PACKAGE_LOCK_MISMATCH = "PACKAGE_LOCK_MISMATCH";

    /** declare 的 {@code umirVersion} 我们不认识（只认 1.0.0）。 */
    public static final String DECLARE_SCHEMA_UNSUPPORTED = "DECLARE_SCHEMA_UNSUPPORTED";

    /** declare 与包内 native 描述符不一致：以 declare 为准，但留一行证据（不是拒绝）。 */
    public static final String DECLARATION_CONFLICT = "declaration.conflict";

    /** sidecar（{@code <jar>.sha256}）缺失：**不知道**这一份是什么，不是「没问题」。 */
    public static final String PACKAGE_SIDECAR_ABSENT = "PACKAGE_SIDECAR_ABSENT";

    private NativeCodes() {}
}
