package net.minecraftforge.client.extensions;

import net.minecraft.class_1920;
import net.minecraft.class_2350;

/**
 * {@code BlockAndTintGetter} 的扩展接口（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.extensions.IForgeBlockAndTintGetter}）。
 *
 * <p><b>用途</b>：模组用 {@code if (getter instanceof IForgeBlockAndTintGetter e)} 拿到按法线算明暗的能力
 * ——这正是这类接口的全部价值：缺了它，模组的 {@code instanceof} 永远为假，然后**静默走另一条路**，
 * 比抛异常难查得多。所以名字、包名、签名必须逐字对上游。
 *
 * <p>上游原文：{@code default float getShade(float nx, float ny, float nz, boolean shade)} →
 * {@code self().m_7717_(Direction.m_122372_(nx, ny, nz), shade)}（即原版
 * {@code getShade(Direction, boolean)}，我们的宿主里它是 {@code class_1920.method_24852}）。
 */
public interface IForgeBlockAndTintGetter {

    default float getShade(float normalX, float normalY, float normalZ, boolean shade) {
        return ((class_1920) this).method_24852(class_2350.method_10142(normalX, normalY, normalZ), shade);
    }
}
