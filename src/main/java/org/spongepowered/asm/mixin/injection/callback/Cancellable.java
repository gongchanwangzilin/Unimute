package org.spongepowered.asm.mixin.injection.callback;

/**
 * 可以取消的回调句柄：上游 0.8.5 的 {@code injection/callback/Cancellable.java:30-52}，原文
 * {@code public interface Cancellable}，三个方法 {@code isCancellable()}、{@code isCancelled()}、
 * {@code cancel() throws CancellationException}。
 *
 * <p>上游的 {@code CallbackInfo} 实现它，模组侧可以按这个接口类型接收回调句柄，
 * 所以我们照上游一样把它声明在本包里，而不是让 {@code CallbackInfo} 只当一个孤立类。
 *
 * <p><b>已实现</b>：三个方法声明（与上游同名同描述符）。
 * <b>未实现</b>：无——上游这个接口就只有这三个方法，没有默认方法。
 */
public interface Cancellable {

    boolean isCancellable();

    boolean isCancelled();

    void cancel() throws CancellationException;
}
