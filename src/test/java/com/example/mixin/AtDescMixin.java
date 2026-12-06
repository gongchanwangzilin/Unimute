package com.example.mixin;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Desc;
import org.spongepowered.asm.mixin.injection.Inject;

/**
 * 一个混合类两处声明：{@code onReturn} 是普通 {@code @At("RETURN")}（会落地），
 * {@code onDesc} 带上游 0.8.5 的 {@code @At.desc}（我们没实现这一维 = **能力缺口**）。
 *
 * <p>存在的理由：{@code --strict} 要升级的正是这一档「形态合法、我们没承载」的声明。用零匹配造缺口不行——
 * 那是模组自己说可以没有的东西（{@code require=0} 的缺席），两档归属完全不同。
 */
@Mixin(MinecraftClient.class)
public class AtDescMixin {

    @Inject(method = "tick()V")
    public void onReturn() {}

    @Inject(
            method = "tick()V",
            at = @At(value = "RETURN", desc = @Desc("Lnet/minecraft/client/MinecraftClient;tick()V")))
    public void onDesc() {}
}
