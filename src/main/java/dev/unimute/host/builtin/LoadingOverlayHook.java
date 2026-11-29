package dev.unimute.host.builtin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 加载层归我们：原版把 {@code class_425}（红底 Mojang 屏）挂上去之后，换成我们的那一份。
 *
 * <p>落点是 {@code class_310#method_18502(Lnet/minecraft/class_4071;)V}（{@code setOverlay}）的 RETURN。
 * 事实依据（{@code javap -p class_310} 原文）：{@code private class_4071 aW} 存当前 overlay、
 * {@code public void a(class_4071)} 是 setter、{@code public class_4071 aJ()} 是 getter；
 * 原版构造完 {@code eud}（{@code class_425}）之后正是调 setter 存它。用同一个 setter 存我们的，
 * 就是「换对象」而不是「叠一层」——绘制时机与插入顺序都不参与，不存在有时在上有时在下。
 *
 * <p><b>处理器只做一件事：调 {@link OverlayBrand}。</b>状态与逻辑都在那个普通类里，理由与
 * {@link WindowTitleHook} 相同：静态字段被合并到目标类而初始化不跟，目标类构造期调用处理器会读到 {@code null}。
 */
@Mixin(targets = "net.minecraft.class_310")
public final class LoadingOverlayHook {

    /** 注入处理器由引擎实例化，因此必须是公开无参构造。 */
    public LoadingOverlayHook() {}

    @Inject(method = "method_18502(Lnet/minecraft/class_4071;)V", at = @At("RETURN"))
    public void inject(CallbackInfo ci) {
        OverlayBrand.replace();
    }
}
