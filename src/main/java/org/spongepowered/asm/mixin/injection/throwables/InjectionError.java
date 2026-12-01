package org.spongepowered.asm.mixin.injection.throwables;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.injection.throwables.InjectionError}：
 * 注入流程里的**不可恢复**错误（{@link Error} 而非异常），上游在「写入点已不可信」时抛它。
 *
 * <p>四个构造器与上游一致。语义即消息 + cause，没有未实现成员。
 */
public class InjectionError extends Error {

    private static final long serialVersionUID = 1L;

    public InjectionError() {
        super();
    }

    public InjectionError(String message) {
        super(message);
    }

    public InjectionError(Throwable cause) {
        super(cause);
    }

    public InjectionError(String message, Throwable cause) {
        super(message, cause);
    }
}
