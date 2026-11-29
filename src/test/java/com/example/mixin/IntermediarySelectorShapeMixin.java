package com.example.mixin;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Inject;

/**
 * 对照组：同样的位置写的是 mediator 形 {@code method_N}，转换期不该记账——
 * 查得到查不到都是索引的事，转换期无权断言它在不在。
 */
@Mixin(MinecraftClient.class)
public class IntermediarySelectorShapeMixin {
    @Inject(method = "method_1234")
    public void onCall() {}
}
