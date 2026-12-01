package dev.unimute.host.builtin;

import net.minecraft.class_2338;
import net.minecraft.class_2680;
import net.minecraft.class_3218;
import net.minecraft.class_5819;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 作物生长事件的注入点：原版 {@code CropBlock#randomTick}（{@code class_2302#method_9514}）的头尾。
 *
 * <p>体型与 {@link InGameHudHook} 一致：宿主自建的注入源，不依赖任何模组声明；派发逻辑全在
 * {@link CropGrowDispatch}，这里只做两件事——HEAD 时问「这一步要不要取消」，RETURN 时通知「这一刻结束了」。
 *
 * <p>HEAD 之所以能代表「这一次生长判定」，是因为 {@code CropBlock#randomTick} 的方法体只有生长分支。
 * 其余上游会发这个事件的方块各有一个同样体型的钩子：{@link StemGrowHook}、{@link NetherWartGrowHook}、
 * {@link SugarCaneGrowHook}、{@link SweetBerryGrowHook}、{@link ChorusFlowerGrowHook}。
 */
@Mixin(targets = "net.minecraft.class_2302")
public final class CropGrowHook {

    /** 注入处理器由引擎实例化，因此必须是公开无参构造。 */
    public CropGrowHook() {}

    @Inject(method = "method_9514(Lnet/minecraft/class_2680;Lnet/minecraft/class_3218;"
            + "Lnet/minecraft/class_2338;Lnet/minecraft/class_5819;)V", at = @At("HEAD"), cancellable = true)
    public void unimuteCropGrowPre(class_2680 state, class_3218 level, class_2338 pos, class_5819 random,
            CallbackInfo ci) {
        if (CropGrowDispatch.before(level, pos, state, false)) {
            ci.cancel();
        }
    }

    @Inject(method = "method_9514(Lnet/minecraft/class_2680;Lnet/minecraft/class_3218;"
            + "Lnet/minecraft/class_2338;Lnet/minecraft/class_5819;)V", at = @At("RETURN"))
    public void unimuteCropGrowPost(class_2680 state, class_3218 level, class_2338 pos, class_5819 random,
            CallbackInfo ci) {
        CropGrowDispatch.after(level, pos);
    }
}
