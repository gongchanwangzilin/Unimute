package org.spongepowered.asm.mixin.injection.callback;

/**
 * 带返回值的注入回调句柄：{@code @Inject(cancellable = true)} 打在非 void 方法上时的回调参数类型。
 *
 * <p>与 {@link CallbackInfo} 同一口径：语义按上游实现，不做「能加载就行」的简化。
 * <ul>
 *   <li>{@link #setReturnValue(Object)} 的入参是<b>擦除后</b>的 {@code Object}——上游就是这么签名的，
 *       因为回调方法在字节码里看到的是擦除类型；</li>
 *   <li>{@link #getReturnValue()} 擦除返回 {@code Object}；</li>
 *   <li>原始类型的取值方法（{@code getReturnValueZ/B/C/S/I/J/F/D}）一个不能少：L4 的变换会按目标方法
 *       的返回类型选对那一个，缺一个就意味着某个返回类型的目标方法编不过。</li>
 * </ul>
 *
 * <p>未赋返回值就取原始类型时会抛 {@link IllegalStateException}，不返回 {@code 0}/{@code false}
 * 这类假值——假值会让「模组忘了 setReturnValue」变成「方法返回 0」的静默错误。
 *
 * @param <T> 目标方法的返回类型（调用点在字节码里表现为擦除类型）
 */
public class CallbackInfoReturnable<T> extends CallbackInfo {

    private T returnValue;

    public CallbackInfoReturnable(String name, boolean cancellable) {
        super(name, cancellable);
    }

    /** 擦除签名与上游一致：回调里拿到的就是 {@code Object}。 */
    public void setReturnValue(Object value) {
        @SuppressWarnings("unchecked")
        T typed = (T) value;
        this.returnValue = typed;
    }

    /** 取回设置的返回值；没设置时返回 {@code null}（引用类型的唯一诚实答案）。 */
    public T getReturnValue() {
        return returnValue;
    }

    public boolean getReturnValueZ() {
        return (Boolean) require("Z");
    }

    public byte getReturnValueB() {
        return (Byte) require("B");
    }

    public char getReturnValueC() {
        return (Character) require("C");
    }

    public short getReturnValueS() {
        return (Short) require("S");
    }

    public int getReturnValueI() {
        return (Integer) require("I");
    }

    public long getReturnValueJ() {
        return (Long) require("J");
    }

    public float getReturnValueF() {
        return (Float) require("F");
    }

    public double getReturnValueD() {
        return (Double) require("D");
    }

    /** 取原始类型的返回值：没设置就抛，不返回假值。 */
    private Object require(String kind) {
        if (returnValue == null) {
            throw new IllegalStateException("注入目标 " + getName() + " 的回调在取 " + kind
                    + " 类型的返回值前没有调用 setReturnValue：宿主不返回默认值");
        }
        return returnValue;
    }
}
