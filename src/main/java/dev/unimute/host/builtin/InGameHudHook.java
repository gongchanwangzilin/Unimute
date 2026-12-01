package dev.unimute.host.builtin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 模组 HUD 叠加层的派发入口：原版 {@code InGameHud#render} 的 HEAD。
 *
 * <p>上游的派发住在 {@code ForgeGui#render} 里，而那个实例只有当 {@code Minecraft.gui} 被换成
 * {@code ForgeGui} 时才存在。我们走另一条合法的路：不动原版 HUD（原版照画），在原版 render 的
 * HEAD 上把「模组登记的叠加层」画一遍——顺序因此是「原版元素 → 模组叠加层」，与上游一致。
 *
 * <p>之前这条链是断的：{@code dispatchOverlays}、{@code new ForgeGui}、{@code GuiOverlayManager.init}
 * 在产品代码里零调用，{@code RenderGuiOverlayEvent} 一次都不会发——模组订阅了也永不回调，
 * 且日志里没有任何一行说明这件事。
 *
 * <p>用 HEAD 而不是 RETURN：RETURN 时原版已经画完，模组叠加层会压在血条/聊天之上；
 * 上游的次序是同层派发，HEAD 更接近，且不依赖 {@code super} 是否真的执行到底。
 */
@Mixin(targets = "net.minecraft.class_329")
public final class InGameHudHook {

    /** 注入处理器由引擎实例化，因此必须是公开无参构造。 */
    public InGameHudHook() {}

    @Inject(method = "method_1753(Lnet/minecraft/class_332;F)V", at = @At("HEAD"))
    public void inject(net.minecraft.class_332 graphics, float partialTick, CallbackInfo ci) {
        HudDispatch.render(graphics, partialTick);
    }
}
