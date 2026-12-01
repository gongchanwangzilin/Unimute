package com.example.mixin;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

/**
 * 「元数据里出现了我们不认识的键」那一组用例的 Mixin 样本。
 *
 * <p>{@code UnknownMetadataKeyGapTest#unknownMixinConfigKeyIsAGapAndTheArtifactStillConverts} 把配置里的
 * {@code mixins: ["AntMixin"]}（package {@code com.example.mixin}）落成真实字节码条目，所以这个名字必须
 * 真的在测试类路径上。缺了它，{@code ModJarBuilder.classBytes} 会抛「测试类不在类路径上」——
 * 那说明夹具坏了，不是判据坏了。
 */
@Mixin(MinecraftClient.class)
public class AntMixin {

    @Overwrite
    public void tick() {}
}
