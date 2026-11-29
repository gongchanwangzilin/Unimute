package com.example.mixin;

import com.example.mod.ExampleMod;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Inject;

/**
 * 第三方对照：目标是模组自己的类，命名空间成员名**本来就是正确形态**（自有类不重映射），一条缺口都不该有。
 */
@Mixin(ExampleMod.class)
public class OwnClassSelectorShapeMixin {
    @Inject(method = "onInitialize")
    public void hook() {}
}
