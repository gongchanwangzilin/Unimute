package dev.unimute.inject;

import java.util.Optional;

/**
 * 计划在「描述符仍未解析」时被取用。
 *
 * <p>「制品声明了什么」与「已解析成什么」是两件事：前者是 {@link InjectionPlan#declaredDescriptor()}（{@code Optional}），
 * 后者是 {@link InjectionPlan#targetDescriptor()}（{@code String}）。裸名选择器是合法形态，所以构造期不能拦；
 * 拦截点在<b>取用那一行</b>——那时若仍未回填，说明流水线漏了一节，属于我方债。
 *
 * <p>码引用 {@link LedgerCodes#INJECT_PLAN_UNRESOLVED_AT_ARBITRATION}（它转引 L1 登记的那一份），
 * 不在这里另写一份字面量：两份字面量并存时，改一处忘另一处，报表就会把它算成「未登记码」。
 */
public final class UnresolvedDescriptorException extends RuntimeException {

    public static final String CODE = LedgerCodes.INJECT_PLAN_UNRESOLVED_AT_ARBITRATION;

    private final String targetClass;
    private final String targetMethod;
    private final String handler;
    private final Optional<InjectionPoint> at;

    public UnresolvedDescriptorException(String targetClass, String targetMethod, String handler,
            Optional<InjectionPoint> at) {
        super(CODE + ": 计划的目标描述符仍未解析"
                + " (targetClass=" + targetClass + ", targetMethod=" + targetMethod
                + ", handler=" + handler + ", at=" + at.map(Object::toString).orElse("无") + ")");
        this.targetClass = targetClass;
        this.targetMethod = targetMethod;
        this.handler = handler;
        this.at = at;
    }

    public String code() {
        return CODE;
    }

    public String targetClass() {
        return targetClass;
    }

    public String targetMethod() {
        return targetMethod;
    }

    public String handler() {
        return handler;
    }

    public Optional<InjectionPoint> at() {
        return at;
    }
}
