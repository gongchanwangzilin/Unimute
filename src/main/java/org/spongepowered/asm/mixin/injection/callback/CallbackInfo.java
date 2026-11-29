package org.spongepowered.asm.mixin.injection.callback;

/**
 * 注入回调的取消句柄：宿主运行期的 Mixin 类型垫片（对应 Mixin 0.8.x 的语义）。
 *
 * <p>为什么由我们提供：Fabric/Forge 的 jar 不进运行期 classpath，而模组字节码的描述符里带着这个类。
 * 宿主里没有它，{@code @Inject} 合入后的类根本 {@code defineClass} 不了——一个合法的模组会在链接期被拒。
 *
 * <p>语义按上游实现，不做「能加载就行」的简化：
 * <ul>
 *   <li>{@link #cancel()} 在 {@code cancellable=false} 时<b>抛异常</b>，不静默忽略——上游就是这么定的，
 *       静默会把「模组写错了」变成「我们悄悄没取消」；</li>
 *   <li>{@link #isCancelled()} 回答是否已取消，{@link #getName()} 回答回调所在目标方法名。</li>
 * </ul>
 *
 * <p>本类实现的是回调句柄本身；上游的 {@code CallbackInfoReturnable} 继承它，见同名包下的那个类。
 * 上游还有 {@code CancellationException} 与 {@code CallbackInfo#isCancelled} 之外的扩展成员
 * （例如 {@code LocalCapture} 的交互），本轮不涉及，遇到即抛 {@link UnsupportedOperationException}。
 */
public class CallbackInfo {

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

    /**
     * 取消目标方法的后续执行。
     *
     * @throws CancellationException 当注入没有声明 {@code cancellable = true} 时。必须是这个具体类型：
     *                               模组会 catch 它，也可能 catch 它的父类 {@code IllegalStateException}
     */
    public void cancel() {
        if (!cancellable) {
            throw new CancellationException("注入目标 " + name + " 的回调不可取消（cancellable=false）："
                    + "模组调用了 cancel() 却没有在注入点声明 cancellable = true");
        }
        cancelled = true;
    }

    /** 是否已经取消。 */
    public boolean isCancelled() {
        return cancelled;
    }

    /** 回调所在的目标方法名。 */
    public String getName() {
        return name;
    }

    @Override
    public String toString() {
        return "CallbackInfo[name=" + name + ", cancellable=" + cancellable + ", cancelled=" + cancelled + "]";
    }
}
