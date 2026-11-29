package org.spongepowered.asm.mixin.injection.callback;

/**
 * 在不可取消的注入回调上调用 {@code cancel()} / {@code setReturnValue(…)} 时抛出的异常。
 *
 * <p><b>上游 0.8.5</b>：{@code org.spongepowered.asm.mixin.injection.callback.CancellationException}
 * 直接继承 {@link RuntimeException}（`Mixin-0.8.5` 头 `155314e`，`injection/callback/CancellationException.java:31`，
 * 原文 {@code public class CancellationException extends RuntimeException}），四个构造器
 * （`:35-48`：无参、{@code String}、{@code Throwable}、{@code String,Throwable}）。
 *
 * <p>继承关系必须一致，这是有后果的：它不是 {@link IllegalStateException} 的子类，
 * 也不是 {@code java.util.concurrent.CancellationException}。模组侧若写
 * {@code catch (IllegalStateException e)} 捕不到上游这个异常，我们用兄弟分支就会让「本该冒到上层」的
 * 调用被模组悄悄吞掉；反过来模组写 {@code catch (RuntimeException e)} 才捕得到，两边都要能对上。
 */
public class CancellationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public CancellationException() {
    }

    public CancellationException(String message) {
        super(message);
    }

    public CancellationException(Throwable cause) {
        super(cause);
    }

    public CancellationException(String message, Throwable cause) {
        super(message, cause);
    }
}
