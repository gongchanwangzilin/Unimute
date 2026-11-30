package dev.unimute.inject;

import java.util.Optional;

/**
 * {@code @Inject(locals = …)} 的捕获模式，五项与上游
 * {@code org.spongepowered.asm.mixin.injection.callback.LocalCapture}（0.8.5，{@code LocalCapture.java:39-69}）逐一对应。
 *
 * <p><b>这个元素不是变量名列表，是一个枚举</b>（{@code Inject.java:209}
 * {@code public LocalCapture locals() default LocalCapture.NO_CAPTURE;}）。{@code CAPTURE_*} 的语义是
 * 「把注入点处<b>整个局部变量帧</b>从第一个非形参槽起、按槽位顺序全部捕获」，处理器签名因此是
 * {@code (目标形参…) + CallbackInfo + (帧里的局部变量…)}——捕获到的局部变量排在 CallbackInfo <b>之后</b>。
 * 三处源码对齐：
 *
 * <ol>
 *   <li>{@code CallbackInjector.java:181-190}：{@code argNames} 在 {@code frameSize} 位置插入 {@code ci}，
 *       局部变量名排在它后面；</li>
 *   <li>{@code Target.java:546-566}：回调描述符在 {@code (形参…L<CallbackInfo>;} 之后逐个追加局部变量描述符；</li>
 *   <li>{@code CallbackInjector.java:709-723}：压栈顺序 {@code this → 形参 → ci → 局部变量}。</li>
 * </ol>
 *
 * <p>写成枚举而不是字符串，是因为「不捕获」「只打印」「捕获但签名对不上时软失败」在字节码上是三种不同产物，
 * 用一个字符串字段承载会让这三条在变换层重新分叉。
 */
public enum LocalsCapture {

    /** 不捕获，上游缺省值（{@code LocalCapture.NO_CAPTURE}）。 */
    NO_CAPTURE(false, false),

    /** 只把落点处的局部变量表打印出来、不注入（{@code LocalCapture.PRINT}，开发期用来抄签名）。 */
    PRINT(false, true),

    /** 捕获整帧；处理器签名对不上时上游软失败、跳过该注入点（{@code LocalCapture.CAPTURE_FAILSOFT}）。 */
    CAPTURE_FAILSOFT(true, false),

    /** 捕获整帧；签名对不上直接报错（{@code LocalCapture.CAPTURE_FAILHARD}）。 */
    CAPTURE_FAILHARD(true, false),

    /**
     * 捕获整帧；签名对不上时上游生成一个必抛 {@code InjectionError} 的桩方法
     * （{@code LocalCapture.CAPTURE_FAILEXCEPTION}）。
     */
    CAPTURE_FAILEXCEPTION(true, false);

    private final boolean captures;
    private final boolean prints;

    LocalsCapture(boolean captures, boolean prints) {
        this.captures = captures;
        this.prints = prints;
    }

    /** 要不要把局部变量帧传进处理器（{@code CAPTURE_*} 三项为真）。 */
    public boolean captures() {
        return captures;
    }

    /** 只打印不注入（{@code PRINT}）。 */
    public boolean prints() {
        return prints;
    }

    /**
     * 注解里写的常量名。不认识的常量返回空，由解析层带码拒绝——上游对这个元素只接受上表五项，
     * 写成别的名字（或写成字符串）在上游同样是读不出来的形态。
     */
    public static Optional<LocalsCapture> of(String constant) {
        for (LocalsCapture mode : values()) {
            if (mode.name().equals(constant)) {
                return Optional.of(mode);
            }
        }
        return Optional.empty();
    }

    /** 五项常量名，拒绝理由里用来告诉作者「这个元素能写什么」。 */
    public static String names() {
        StringBuilder joined = new StringBuilder();
        for (LocalsCapture mode : values()) {
            if (!joined.isEmpty()) {
                joined.append('/');
            }
            joined.append(mode.name());
        }
        return joined.toString();
    }
}
