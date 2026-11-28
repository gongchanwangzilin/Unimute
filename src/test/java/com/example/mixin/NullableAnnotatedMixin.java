package com.example.mixin;

import net.minecraft.client.MinecraftClient;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

/** 带空值注解的合法 Mixin：@Nullable 不改变注入目标集合。 */
@Mixin(MinecraftClient.class)
public class NullableAnnotatedMixin {
    @Nullable
    @Overwrite
    public void tick() {}
}
