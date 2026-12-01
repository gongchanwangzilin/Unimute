package org.spongepowered.asm.mixin.injection.invoke.arg;

/**
 * 实参个数不符（对标 Mixin 0.8.5 的同名类：{@code extends IllegalArgumentException}，构造器
 * {@code (IILjava/lang/String;)V}）。
 *
 * <p>三个参数的含义与上游一致：{@code actual} 实到几个、{@code expected} 应有几个、{@code message}
 * 指明是哪一组实参（上游 {@code setAll} 传的是 {@code "the input arguments"}）。
 */
public class ArgumentCountException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    private final int actual;
    private final int expected;

    public ArgumentCountException(int actual, int expected, String message) {
        super("Invalid argument count for " + message + ": expected " + expected + ", got " + actual);
        this.actual = actual;
        this.expected = expected;
    }

    /** 实到几个。 */
    public int getActual() {
        return this.actual;
    }

    /** 应有几个。 */
    public int getExpected() {
        return this.expected;
    }
}
