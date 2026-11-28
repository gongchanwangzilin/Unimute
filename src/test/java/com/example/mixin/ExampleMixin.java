package com.example.mixin;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

/** 最小模组样本的 Mixin：以排他策略覆盖 MinecraftClient#tick()V。 */
@Mixin(MinecraftClient.class)
public class ExampleMixin {
    @Overwrite
    public void tick() {}
}
