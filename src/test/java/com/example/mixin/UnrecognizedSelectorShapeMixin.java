package com.example.mixin;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Inject;

/**
 * 反例样本：目标类点名为 MC 类，选择器却是模组自己的名字（`com.example.mixin.` 前缀（配置的 package），判据读作 MOD_OWN）。
 *
 * <p>这种形态既不是 intermediary（{@code method_/field_}）也不是 SRG（{@code m_/f_}），
 * 也不是官方名——我们既不能解析它，也不能断言成员不存在，必须照旧按能力缺口出码。
 * 它与 {@link NamedSelectorShapeMixin} 成对：后者是官方名、已判承载，前者仍是「认不出」。
 */
@Mixin(MinecraftClient.class)
public class UnrecognizedSelectorShapeMixin {
    @Inject(method = "com.example.mixin.Helper.render")
    public void onRender() {}
}
