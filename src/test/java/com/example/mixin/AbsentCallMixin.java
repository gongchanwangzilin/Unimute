package com.example.mixin;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 目标类在、目标方法在，但注解指向的调用点在方法体里一处都没有——这是<b>零匹配</b>，不是「目标缺失」。
 *
 * <p>存在的理由：{@code T1TailsProductionTest#defaultRequireZeroAloneLetsAMissingTargetBeSkipped} 要验
 * 「{@code defaultRequire=0} 时零匹配放行」。原来的夹具用的是 {@code @Overwrite} 样本 + 空宿主，跳过原因是
 * 「目标类整个不存在」，走的是 {@code required} 的缺席语义，与零匹配的宽容毫无关系——那条用例测不到自己
 * 那个分支。<b>一条测不到自己那个分支的用例，等于这个位置一直没有检查。</b>
 *
 * <p>宿主桩 {@code net.minecraft.client.MinecraftClient#tick()V} 的方法体是空的，因此这里指向的
 * {@code render()V} 调用在 {@code tick()} 里一处都不存在；类与 {@code tick()V} 本身都在，目标解析得出来。
 */
@Mixin(MinecraftClient.class)
public class AbsentCallMixin {

    @Inject(
            method = "tick()V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/MinecraftClient;render()V"))
    public void onTick(CallbackInfo callback) {}
}
