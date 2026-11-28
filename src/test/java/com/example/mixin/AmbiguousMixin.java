package com.example.mixin;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Inject;

/** 选择器缺少方法描述符的 Mixin：v1 必须拒绝，而不是猜测目标成员。 */
@Mixin(MinecraftClient.class)
public class AmbiguousMixin {
    @Inject(method = {"tick"})
    public void onTick() {}
}
