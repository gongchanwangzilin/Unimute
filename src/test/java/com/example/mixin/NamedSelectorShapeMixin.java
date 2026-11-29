package com.example.mixin;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Inject;

/**
 * 形态判据样本：目标是 MC 类，选择器写的是**命名空间成员名**（mojmap 形），制品又不带 refmap。
 * 这是「我们认不出这个形态」，既不能解析，也不能断言成员不存在。
 */
@Mixin(MinecraftClient.class)
public class NamedSelectorShapeMixin {
    @Inject(method = "render")
    public void onRender() {}
}
