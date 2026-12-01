package dev.unimute.host.builtin;

import net.minecraft.class_1268;
import net.minecraft.class_1269;
import net.minecraft.class_1657;
import net.minecraft.class_1799;
import net.minecraft.class_1937;
import net.minecraft.class_2338;
import net.minecraft.class_2350;
import net.minecraft.class_2846;
import net.minecraft.class_3222;
import net.minecraft.class_3965;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 玩家交互事件的注入点：服务端 {@code ServerPlayerGameMode}（{@code class_3225}）的两个入口。
 *
 * <ul>
 *   <li>{@code useItemOn}（{@code method_14262}）—— 右键方块，对应上游 {@code ForgeHooks.onRightClickBlock}</li>
 *   <li>{@code handleBlockBreakAction}（{@code method_14263}）—— 左键方块，对应上游 {@code ForgeHooks.onLeftClickBlock}</li>
 * </ul>
 *
 * <p>只在 HEAD 拦取消：被取消时右键按事件的 {@code getCancellationResult()} 返回、左键整段跳过。
 * {@code useBlock}/{@code useItem} 的 {@code DENY}/{@code ALLOW} 要改方法中段的分支，属登记在案的能力缺口，
 * 由 {@link PlayerInteractDispatch} 逐条打 {@code PLAYER_INTERACT_TRIGGER_UNSUPPORTED}。
 *
 * <p>两个注入点写在同一个 mixin 里：它们的目标是同一个类，分成两个 mixin 会让同一个类被变换两遍，
 * 而注入链条的每一环都必须作用在上一个环的结果上——少一环就是少一次派发，日志里什么都没有。
 */
@Mixin(targets = "net.minecraft.class_3225")
public final class PlayerInteractHook {

    /**
     * {@code handleBlockBreakAction} 的形参里没有玩家：玩家是这个实例的 {@code player} 字段
     * （{@code field_14008}）。处理器合进宿主类之后读的就是宿主的字段，所以这里按 {@code @Shadow} 声明。
     */
    @Shadow
    private class_3222 field_14008;

    /** 注入处理器由引擎实例化，因此必须是公开无参构造。 */
    public PlayerInteractHook() {}

    @Inject(method = "method_14262(Lnet/minecraft/class_3222;Lnet/minecraft/class_1937;Lnet/minecraft/class_1799;"
            + "Lnet/minecraft/class_1268;Lnet/minecraft/class_3965;)Lnet/minecraft/class_1269;",
            at = @At("HEAD"), cancellable = true)
    public void unimuteRightClickBlock(class_3222 player, class_1937 level, class_1799 stack, class_1268 hand,
            class_3965 hit, CallbackInfoReturnable<class_1269> cir) {
        Object result = PlayerInteractDispatch.rightClickBlock(player, hand, hit);
        if (result != null) {
            cir.setReturnValue((class_1269) result);
        }
    }

    @Inject(method = "method_14263(Lnet/minecraft/class_2338;Lnet/minecraft/class_2846$class_2847;"
            + "Lnet/minecraft/class_2350;II)V", at = @At("HEAD"), cancellable = true)
    public void unimuteLeftClickBlock(class_2338 pos, class_2846.class_2847 action, class_2350 direction,
            int maxY, int sequence, CallbackInfo ci) {
        if (PlayerInteractDispatch.leftClickBlock(field_14008, pos, direction, action)) {
            ci.cancel();
        }
    }
}
