package org.spongepowered.asm.mixin.injection.throwables;

import org.spongepowered.asm.mixin.injection.selectors.ISelectorContext;
import org.spongepowered.asm.mixin.injection.struct.InjectionInfo;
import org.spongepowered.asm.mixin.throwables.MixinException;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.injection.throwables.InvalidInjectionException}：
 * 一条注入声明不合法（写入点找不到、参数形态不对…）。语料 31 个制品，绝大多数是**注入器作者 catch 它**
 * 再换成自己的诊断。
 *
 * <p><b>已实现</b>：两个上游构造器 {@code (ISelectorContext, String)} 与 {@code (InjectionInfo, String)}，
 * 消息前缀按上游拼（{@code "Invalid injection ..."}），cause 版本也有。
 * 上游还有 {@code getContext()}/{@code getInjectionInfo()} 存取器，我们**未声明**——那两个要
 * 完整的选择器上下文对象，而我们的上下文只作答了类型身份（见 {@code ISelectorContext}）。
 */
public class InvalidInjectionException extends MixinException {

    private static final long serialVersionUID = 1L;

    public InvalidInjectionException(ISelectorContext context, String message) {
        super(describe(context) + message);
    }

    public InvalidInjectionException(InjectionInfo info, String message) {
        super(describe(info) + message);
    }

    public InvalidInjectionException(ISelectorContext context, String message, Throwable cause) {
        super(describe(context) + message, cause);
    }

    public InvalidInjectionException(InjectionInfo info, String message, Throwable cause) {
        super(describe(info) + message, cause);
    }

    private static String describe(ISelectorContext context) {
        return context == null ? "Invalid injection: " : "Invalid injection for " + context + ": ";
    }

    private static String describe(InjectionInfo info) {
        return info == null ? "Invalid injection: " : "Invalid injection for " + info + ": ";
    }
}
