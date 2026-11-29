package dev.unimute.host.builtin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 启动画面上的状态字：落点是原版加载屏 {@code class_425} 的 {@code render} 末尾。
 *
 * <p>为什么不换 overlay：上一版用 {@code class_310#method_18502} 的 RETURN 把原版加载层换成我们自己的
 * 深色面板，等于自绘一屏，且没按缩放换算，右半屏是黑的。用户口径是「回到原版，只往它的语言里灌数据」，
 * 所以这里**不动任何对象**，只是在原版画完 logo 与进度条之后，紧接着用原版字体在进度条上方写几行。
 *
 * <p>处理器只做两件事：{@link SplashStatus#draw} 与 {@link WindowBrand#enforce}（第一帧就要是我们的标题）。
 * 状态与逻辑都在普通类里，理由与 {@link WindowTitleHook} 相同：静态字段被合并到目标类而初始化不跟，
 * 目标类构造期调用处理器会读到 {@code null}。
 */
@Mixin(targets = "net.minecraft.class_425")
public final class LoadingOverlayHook {

    /** 注入处理器由引擎实例化，因此必须是公开无参构造。 */
    public LoadingOverlayHook() {}

    @Inject(method = "method_25394(Lnet/minecraft/class_332;IIF)V", at = @At("RETURN"))
    public void inject(net.minecraft.class_332 graphics, int mouseX, int mouseY, float delta, CallbackInfo ci) {
        SplashStatus.draw(graphics);
        WindowBrand.enforce();
    }
}
