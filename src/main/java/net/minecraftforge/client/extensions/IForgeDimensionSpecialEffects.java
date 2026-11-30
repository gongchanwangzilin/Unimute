package net.minecraftforge.client.extensions;

import net.minecraft.class_4184;
import net.minecraft.class_4587;
import net.minecraft.class_638;
import net.minecraft.class_765;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * {@code DimensionSpecialEffects} 的扩展接口（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.extensions.IForgeDimensionSpecialEffects}）。
 *
 * <p><b>这五个成员全是上游的真值，不是骨架</b>：四个 {@code render*}/{@code tickRain} 的上游默认实现
 * 就是 {@code return false;}，{@code adjustLightmapColors} 的上游默认实现是空体。
 * 语义要看清——**返回 {@code true} 的含义是「这个维度自己画了，原版别再画」**，所以默认的 {@code false}
 * 恰恰是「交给原版」，不是「什么都不做」。模组的维度效果类会覆写其中几个，覆写生效的前提是我们这条
 * 接口存在且方法签名逐字相同（描述符里含 {@code PoseStack}/{@code Camera}/{@code Matrix4f} 这些类）。
 *
 * <p>原版 {@code class_5294}（真客户端 jar 核对过）**没有**这四个 render/tick 钩子，也没有
 * {@code adjustLightmapColors}——它们全是 Forge 往这个类上注入的，所以模组只能通过本接口拿到。
 */
public interface IForgeDimensionSpecialEffects {

    /** @return 上游语义：{@code true} 表示这个维度自己画了云，原版跳过 */
    default boolean renderClouds(class_638 level, int ticks, float partialTick, class_4587 poseStack,
            double camX, double camY, double camZ, Matrix4f projectionMatrix) {
        return false;
    }

    /** @return 上游语义：{@code true} 表示这个维度自己画了天空，原版跳过 */
    default boolean renderSky(class_638 level, int ticks, float partialTick, class_4587 poseStack,
            class_4184 camera, Matrix4f projectionMatrix, boolean isFoggy, Runnable setupFog) {
        return false;
    }

    /** @return 上游语义：{@code true} 表示这个维度自己画了雨雪，原版跳过 */
    default boolean renderSnowAndRain(class_638 level, int ticks, float partialTick, class_765 lightTexture,
            double camX, double camY, double camZ) {
        return false;
    }

    /** @return 上游语义：{@code true} 表示这个维度自己推进雨的状态，原版不推 */
    default boolean tickRain(class_638 level, int ticks, class_4184 camera) {
        return false;
    }

    /** 调整光贴图配色（每个 16×16 的 sky/block 亮度组合各调一次）；{@code colors} 是就地改的 {@code [r, g, b]}。 */
    default void adjustLightmapColors(class_638 level, float partialTicks, float skyDarken,
            float blockLightRedFlicker, float skyLight, int pixelX, int pixelY, Vector3f colors) {}
}
