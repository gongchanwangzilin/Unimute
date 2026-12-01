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
 * 作物生长事件的注入点：原版 {@code SugarCaneBlock#randomTick}（{@code net.minecraft.class_2523#method_9514}）的头尾。
 *
 * <p>上游在这里发 {@code BlockEvent.CropGrowEvent}（1.20.x 的 SugarCaneBlock 补丁把这一段整体包进 onCropsGrowPre/Post，而它长在正上方那一格）。体型与 {@link CropGrowHook} 一致：
 * 派发逻辑全在 {@link CropGrowDispatch}，这里只做两件事——HEAD 时问「这一步要不要取消」，
 * RETURN 时通知「这一刻结束了」。{@code method_9514} 是 {@code Block#randomTick} 的 intermediary 名，
 * 子类 override 由整份重写按继承链改名（tiny 表只登记声明类，不按类各写一行）。
 */
@Mixin(targets = "net.minecraft.class_2523")
public final class SugarCaneGrowHook {

    /** 注入处理器由引擎实例化，因此必须是公开无参构造。 */
    public SugarCaneGrowHook() {}

    @Inject(method = "method_9514(Lnet/minecraft/class_2680;Lnet/minecraft/class_3218;Lnet/minecraft/class_2338;Lnet/minecraft/class_5819;)V", at = @At("HEAD"), cancellable = true)
    public void unimuteCropGrowPre(class_2680 state, class_3218 level, class_2338 pos, class_5819 random,
            CallbackInfo ci) {
        if (CropGrowDispatch.before(level, pos, state, true)) {
            ci.cancel();
        }
    }

    @Inject(method = "method_9514(Lnet/minecraft/class_2680;Lnet/minecraft/class_3218;Lnet/minecraft/class_2338;Lnet/minecraft/class_5819;)V", at = @At("RETURN"))
    public void unimuteCropGrowPost(class_2680 state, class_3218 level, class_2338 pos, class_5819 random,
            CallbackInfo ci) {
        CropGrowDispatch.after(level, pos);
    }
}
