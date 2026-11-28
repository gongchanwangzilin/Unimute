package com.example.mixin;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Inject;

/**
 * 非排他策略样本：同一个注入点用 {@code @Inject}（INJECT 策略），
 * 用来证明「只改一处注册」会让 trace 在第一处注册条目上分叉。
 */
@Mixin(MinecraftClient.class)
public class InjectMixin {
    @Inject(method = "tick()V")
    public void onTick() {}
}
