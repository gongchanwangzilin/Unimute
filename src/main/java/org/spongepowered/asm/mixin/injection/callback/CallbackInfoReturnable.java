package org.spongepowered.asm.mixin.injection.callback;

/**
 * 带返回值的注入回调句柄：{@code cancellable = true} 打在非 void 方法上时的回调参数类型。
 *
 * <h2>上游 0.8.5（{@code Mixin-0.8.5} 头 {@code 155314e}，{@code injection/callback/CallbackInfoReturnable.java}）</h2>
 *
 * <p><b>已实现</b>（与上游同名同参数类型，描述符逐个对齐）：
 * <ul>
 *   <li>九个构造器（`:42-98`）：{@code (String, boolean)}、{@code (String, boolean, R)}，
 *       以及 {@code (String, boolean, B/C/D/F/I/J/S/Z)} 八个原始类型重载。上游的注入代码按目标方法返回类型
 *       选其中之一（{@code CallbackInfo.getConstructorDescriptor(Type)}，{@code CallbackInfo.java:125-135}），
 *       少一个就意味着某类返回类型的目标方法链接期 {@code NoSuchMethodError}；</li>
 *   <li>{@code setReturnValue(R)}（`:105-108`）——<b>先调 {@code super.cancel()}</b>，因此不可取消时同样抛
 *       {@link CancellationException}，原文就是这两行：{@code super.cancel();} 然后 {@code this.returnValue = returnValue;}。
 *       顺序不能颠倒：先写回再取消就变成了「不可取消的回调也改了返回值」；</li>
 *   <li>{@code getReturnValue()}（`:111`），擦除后描述符 {@code ()Ljava/lang/Object;}；</li>
 *   <li>八个原始类型特化取值器 {@code getReturnValueB/C/D/F/I/J/S/Z}（`:117-124`，上游注释
 *       「避免在字节码里生成拆箱转换」）：未设置过时返回该类型零值，类型不相容时由窄化本身抛
 *       {@link ClassCastException}。缺任何一个，模组写 {@code cir.getReturnValueI()} 就链接期失败。</li>
 * </ul>
 *
 * <p><b>未实现</b>（上游有、我们没有）：
 * <ul>
 *   <li>包私有静态助手 {@code getReturnAccessor(Type)}、{@code getReturnDescriptor(Type)}（`:103-117`）。
 *       同 {@code CallbackInfo} 的理由：只给上游自己的 {@code CallbackInjector} 用，签名带
 *       {@code org.objectweb.asm.Type}，声明出来就把 ASM 拉进运行期描述符，而运行期没有 ASM。</li>
 * </ul>
 *
 * <p>{@code getReturnValue()} 在没设置过时返回 {@code null}（引用类型的唯一诚实答案），
 * 与上游一致——上游字段初值就是 {@code null}，八个原始类型取值器各自折成零值。
 *
 * @param <R> 目标方法的返回类型（调用点在字节码里表现为擦除类型）
 */
public class CallbackInfoReturnable<R> extends CallbackInfo {

    private R returnValue;

    public CallbackInfoReturnable(String name, boolean cancellable) {
        super(name, cancellable);
        this.returnValue = null;
    }

    public CallbackInfoReturnable(String name, boolean cancellable, R returnValue) {
        super(name, cancellable);
        this.returnValue = returnValue;
    }

    public CallbackInfoReturnable(String name, boolean cancellable, byte returnValue) {
        super(name, cancellable);
        this.returnValue = cast(Byte.valueOf(returnValue));
    }

    public CallbackInfoReturnable(String name, boolean cancellable, char returnValue) {
        super(name, cancellable);
        this.returnValue = cast(Character.valueOf(returnValue));
    }

    public CallbackInfoReturnable(String name, boolean cancellable, double returnValue) {
        super(name, cancellable);
        this.returnValue = cast(Double.valueOf(returnValue));
    }

    public CallbackInfoReturnable(String name, boolean cancellable, float returnValue) {
        super(name, cancellable);
        this.returnValue = cast(Float.valueOf(returnValue));
    }

    public CallbackInfoReturnable(String name, boolean cancellable, int returnValue) {
        super(name, cancellable);
        this.returnValue = cast(Integer.valueOf(returnValue));
    }

    public CallbackInfoReturnable(String name, boolean cancellable, long returnValue) {
        super(name, cancellable);
        this.returnValue = cast(Long.valueOf(returnValue));
    }

    public CallbackInfoReturnable(String name, boolean cancellable, short returnValue) {
        super(name, cancellable);
        this.returnValue = cast(Short.valueOf(returnValue));
    }

    public CallbackInfoReturnable(String name, boolean cancellable, boolean returnValue) {
        super(name, cancellable);
        this.returnValue = cast(Boolean.valueOf(returnValue));
    }

    /**
     * 写回返回值并取消目标方法。
     *
     * @throws CancellationException 当注入没有声明 {@code cancellable = true} 时（上游先调 {@code super.cancel()}）
     */
    public void setReturnValue(R returnValue) throws CancellationException {
        super.cancel();
        this.returnValue = returnValue;
    }

    /** 擦除签名与上游一致：{@code ()Ljava/lang/Object;}。 */
    public R getReturnValue() {
        return returnValue;
    }

    public byte getReturnValueB() {
        return returnValue == null ? 0 : (Byte) returnValue;
    }

    public char getReturnValueC() {
        return returnValue == null ? 0 : (Character) returnValue;
    }

    public double getReturnValueD() {
        return returnValue == null ? 0.0 : (Double) returnValue;
    }

    public float getReturnValueF() {
        return returnValue == null ? 0.0F : (Float) returnValue;
    }

    public int getReturnValueI() {
        return returnValue == null ? 0 : (Integer) returnValue;
    }

    public long getReturnValueJ() {
        return returnValue == null ? 0 : (Long) returnValue;
    }

    public short getReturnValueS() {
        return returnValue == null ? (short) 0 : (Short) returnValue;
    }

    public boolean getReturnValueZ() {
        return returnValue == null ? false : (Boolean) returnValue;
    }

    /** 上游那九个构造器就是裸的 {@code (R) value} 强转，这里同样不检查类型。 */
    @SuppressWarnings("unchecked")
    private static <R> R cast(Object value) {
        return (R) value;
    }
}
