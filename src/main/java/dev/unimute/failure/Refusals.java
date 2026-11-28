package dev.unimute.failure;

/**
 * 拒绝记录的唯一构造入口。静态检查规则 SC002 认定的合法“拒绝汇”就是这里的 {@code refuse} 系列方法：
 * catch 块要么抛出，要么调用本类的汇聚方法，不允许第三种出路。
 */
public final class Refusals {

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
