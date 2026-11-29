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
 * <p>{@link #getReturnValue()} 在没设置过时<b>返回零值而不抛</b>：真实语料的用法是「读当前值再决定」，
 * 抛异常会把一个正常分支变成崩溃。原始类型取值按上游窄化，类型不相容时让它抛 {@link ClassCastException}。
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

    /**
     * 取原始类型的返回值：没设置过时返回该类型的零值（上游语义），类型不相容时由窄化本身抛
     * {@link ClassCastException}——不做「顺带修一下」的转换。
     */
    private Object require(String kind) {
        return returnValue == null ? zeroValue(kind) : returnValue;
    }

    /** 各类原始类型的零值：与 JVM 字段默认值一致。 */
    private static Object zeroValue(String kind) {
        char first = kind.charAt(0);
        char second = kind.length() > 1 ? kind.charAt(1) : ' ';
        // 键形如 "Z"/"I"/"J"/"Ljava...;"；这里只处理调用方传进来的原始类型代号与引用类型两种情形。
        return switch (first) {
            case 'Z' -> Boolean.FALSE;
            case 'B' -> (byte) 0;
            case 'C' -> (char) 0;
            case 'S' -> (short) 0;
            case 'I' -> 0;
            case 'J' -> 0L;
            case 'F' -> 0.0f;
            case 'D' -> 0.0d;
            case 'L' -> null;
            default -> throw new UnsupportedOperationException("未实现的返回值类型: " + kind + second);
        };
    }
}
