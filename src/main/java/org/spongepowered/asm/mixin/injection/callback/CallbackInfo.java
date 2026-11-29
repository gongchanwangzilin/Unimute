package org.spongepowered.asm.mixin.injection.callback;

/**
 * 注入回调的取消句柄：宿主运行期的 Mixin 类型垫片。
 *
 * <p>为什么由我们提供：Fabric/Forge 的 jar 不进运行期 classpath，而模组字节码的描述符里带着这个类。
 * 宿主里没有它，{@code @Inject} 合入后的类根本 {@code defineClass} 不了——一个合法的模组会在链接期被拒。
 *
 * <h2>上游 0.8.5（{@code Mixin-0.8.5} 头 {@code 155314e}，{@code injection/callback/CallbackInfo.java}）</h2>
 *
 * <p><b>已实现</b>（与上游同名同描述符）：
 * <ul>
 *   <li>{@code CallbackInfo(String name, boolean cancellable)}（`:61-64`）——注入代码唯一会用的构造器；</li>
 *   <li>{@code getId()}（`:73-75`，返回 {@code name}；上游由 {@code @Inject#id} 覆盖默认值）；</li>
 *   <li>{@code isCancellable()}（`:85-88`，final）；{@code isCancelled()}（`:90-93`，final）；</li>
 *   <li>{@code cancel()}（`:99-105`）——不可取消时<b>抛</b> {@link CancellationException}，原文
 *       {@code throw new CancellationException(String.format("The call %s is not cancellable.", this.name));}；</li>
 *   <li>{@code toString()}（`:81-83`），输出格式与上游一致。</li>
 *   <li>上游 `:37` 声明 {@code implements Cancellable}，本类同样实现 {@link Cancellable}。</li>
 * </ul>
 *
 * <p><b>未实现</b>（上游有、我们没有，调用即错，不会返回假值）：
 * <ul>
 *   <li>包私有静态助手 {@code getCallInfoClassName()}、{@code getConstructorDescriptor(Type)}、
 *       {@code getConstructorDescriptor()}、{@code getIsCancelledMethodName()}、
 *       {@code getIsCancelledMethodSig()}（`:109-147`）——只给上游自己的 {@code CallbackInjector} 用，
 *       不在模组引用面上；我们自己的注入变换自己算这些描述符。</li>
 *   <li><b>唯一一个上游 public 而我们必须省略的成员</b>：{@code public static String getCallInfoClassName(Type)}
 *       （`:121-123`）。它的形参是 {@code org.objectweb.asm.Type}，而这个类型在运行期 classpath 上不存在
 *       （ASM 不进宿主的运行期面），声明出来等于给这个类挂一个解析不了的描述符：任何反射方法表
 *       （{@code getDeclaredMethods()} → {@code getParameterTypes()}）都会 {@code NoClassDefFoundError}。
 *       后果要说清：若有模组调它，得到的是 {@code NoSuchMethodError}，不是假值。实际语料里没有这种调用
 *       （它是给注入器作者用的）。要补齐的前提是运行期先有 ASM，那是另一件事。</li>
 * </ul>
 *
 * <p>语义不做「能加载就行」的简化：静默忽略一次 {@code cancel()} 会把「模组写错了」变成
 * 「我们悄悄没取消」，而模组会按 {@link #isCancelled()} 分支。
 */
public class CallbackInfo implements Cancellable {

    private final String name;
    private final boolean cancellable;
    private boolean cancelled;

    /**
     * @param name        回调所在的目标方法名（上游用它在错误信息里指明位置）
     * @param cancellable 目标注入是否声明了 {@code cancellable = true}
     */
    public CallbackInfo(String name, boolean cancellable) {
        this.name = name;
        this.cancellable = cancellable;
    }

    /** 注入器 ID：上游 {@code getId()} 默认返回方法名，{@code @Inject#id} 可覆盖。 */
    public String getId() {
        return name;
    }

    @Override
    public final boolean isCancellable() {
        return cancellable;
    }

    @Override
    public final boolean isCancelled() {
        return cancelled;
    }

    /**
     * 取消目标方法的后续执行。
     *
     * @throws CancellationException 当注入没有声明 {@code cancellable = true} 时。必须是这个具体类型：
     *                               上游声明的是 {@code cancel() throws CancellationException}，
     *                               模组侧按 {@code catch (RuntimeException)} 或这个类型本身捕
     */
    @Override
    public void cancel() throws CancellationException {
        if (!cancellable) {
            throw new CancellationException(String.format("The call %s is not cancellable.", name));
        }
        cancelled = true;
    }

    /** 与上游同格式：{@code CallbackInfo[TYPE=…,NAME=…,CANCELLABLE=…]}。 */
    @Override
    public String toString() {
        return String.format("CallbackInfo[TYPE=%s,NAME=%s,CANCELLABLE=%s]",
                getClass().getSimpleName(), name, cancellable);
    }
}
