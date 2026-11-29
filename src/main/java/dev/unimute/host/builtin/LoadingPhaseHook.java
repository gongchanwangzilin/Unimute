package dev.unimute.host.builtin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 加载阶段的收工信号：原版 {@code class_310#method_18502(Lnet/minecraft/class_4071;)V}（{@code setOverlay}）
 * 的 RETURN。
 *
 * <p><b>为什么要挂在原版身上</b>：用户报的是「后边已经加载完成了，我都听见音乐了，还显示正在加载——
 * 这个页面直接糊上」。上一版把原版加载层换成了我们自己的 overlay 对象，而那个对象的「画完了吗」永远为假，
 * 于是原版一直不撤它：**判据写在我们自己身上，就永远不会结束**。现在绘制只发生在原版加载屏自己的
 * {@code render} 里（{@code LoadingOverlayHook}），而本类只做一件事：听原版什么时候把 overlay 换掉
 * （加载屏收工时它自己换成 {@code null}），然后打一行台账。
 *
 * <p>台账行格式固定为 {@code unimute ui loading-overlay detached screen=<当前屏>}：截图只能看到一瞬间，
 * 日志才能证明「音乐响的时候我们没有在写正在加载」这个时序。
 *
 * <p>本类不动任何状态：不设 currentScreen、不换 overlay、不改 z 序。
 */
@Mixin(targets = "net.minecraft.class_310")
public final class LoadingPhaseHook {

    /** 注入处理器由引擎实例化，因此必须是公开无参构造。 */
    public LoadingPhaseHook() {}

    @Inject(method = "method_18502(Lnet/minecraft/class_4071;)V", at = @At("RETURN"))
    public void inject(net.minecraft.class_4071 overlay, CallbackInfo ci) {
        SplashStatus.overlayReplaced(overlay);
    }
}
