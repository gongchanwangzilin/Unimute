package dev.unimute.failure;

/**
 * 拒绝记录的唯一构造入口。静态检查规则 SC002 认定的合法“拒绝汇”就是这里的 {@code refuse} 系列方法：
 * catch 块要么抛出，要么调用本类的汇聚方法，不允许第三种出路。
 */
public final class Refusals {

    /**
     * 两个制品声明了同一个模组标识：**拒绝并停止**，不做「先到者胜」也不做降级。
     *
     * <p>理由：主流加载器在同一个加载器里遇到重名同样会死，替用户挑一个等于把可预见的崩溃
     * 推迟到运行期。detail 必须给出两个制品文件名、各自的来源格式与各自的版本，让人一眼能看出
     * 是谁和谁撞了。同一个 jar 被放两次（标识与 sha 都相同）不是冲突，那是同一件东西，跳过即可。
     */
    public static final String MOD_ID_DUPLICATE = "MOD_ID_DUPLICATE";

    private Refusals() {}

    public static LoadRefusal refuse(FailureClassifier.Draft draft) {
        return FailureClassifier.classify(draft);
    }

    /** 加载器能力缺口：与具体模组无关的不变量被破坏。 */
    public static LoadRefusal capabilityGap(
            String component, String invariant, String clause, String code, String subject, String detail) {
        return refuse(new FailureClassifier.Draft(
                code, subject, clause, detail, new Attribution.LoaderInternal(component, invariant, true)));
    }
}
