package com.example.other.mixin;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

/** 冲突场景：与 ExampleMixin 争夺同一个排他插槽 MinecraftClient#tick()V。 */
@Mixin(MinecraftClient.class)
public class OtherMixin {
    @Overwrite
    public void tick() {}
}
