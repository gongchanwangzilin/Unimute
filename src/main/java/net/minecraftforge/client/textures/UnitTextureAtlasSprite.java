package net.minecraftforge.client.textures;

import net.minecraft.class_1011;
import net.minecraft.class_1058;
import net.minecraft.class_1079;
import net.minecraft.class_2960;
import net.minecraft.class_7764;
import net.minecraft.class_7771;

/**
 * UV 铺满整张纹理的辅助精灵（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.textures.UnitTextureAtlasSprite}）。
 *
 * <p>上游原文（{@code forge-1.20.1-47.4.28-sources.jar}）：
 * <pre>
 * public static final ResourceLocation LOCATION = new ResourceLocation("forge", "unit");
 * public static final UnitTextureAtlasSprite INSTANCE = new UnitTextureAtlasSprite();
 * private UnitTextureAtlasSprite() {
 *     super(LOCATION, new SpriteContents(LOCATION, new FrameSize(1,1), new NativeImage(1,1,false),
 *             AnimationMetadataSection.EMPTY), 1, 1, 0, 0);
 * }
 * public float m_118367_(double u) { return (float) u / 16; }
 * public float m_118393_(double v) { return (float) v / 16; }
 * </pre>
 *
 * <p><b>为什么必须是真实例</b>：语料在方法体里取 {@code INSTANCE}（1 个模组类）拿它当「不属于任何图集的
 * quad」的精灵。给 {@code null} 会让那条 quad 的 UV 直接 NPE；每次 new 一个会让 {@code ==} 比较失效。
 *
 * <p>类型用 intermediary 名：{@code class_1058} = {@code TextureAtlasSprite}、
 * {@code class_7764} = {@code SpriteContents}、{@code class_7771} = {@code FrameSize}、
 * {@code class_1011} = {@code NativeImage}、{@code class_1079} = {@code AnimationMetadataSection}。
 *
 * <p><b>一处与上游源码的差别</b>：上游那行 {@code SpriteContents} 用了 5 个实参（多一个帧列表），
 * 而 1.20.1 真客户端 jar 里的构造器是
 * {@code class_7764(ResourceLocation, FrameSize, NativeImage, AnimationMetadataSection)}（4 个实参，
 * {@code javap -p} 原文）。这里按真 jar 的签名构造——上游源码那一版对不上它自己声明的目标版本。
 */
public class UnitTextureAtlasSprite extends class_1058 {

    public static final class_2960 LOCATION = new class_2960("forge", "unit");

    public static final UnitTextureAtlasSprite INSTANCE = new UnitTextureAtlasSprite();

    private UnitTextureAtlasSprite() {
        super(LOCATION,
                new class_7764(LOCATION, new class_7771(1, 1), new class_1011(1, 1, false), class_1079.field_21768),
                1, 1, 0, 0);
    }

    /** 上游 {@code m_118367_}（{@code getU(double)}）：整张纹理铺在 0..1，所以按 16 归一。 */
    @Override
    public float method_4580(double u) {
        return (float) u / 16;
    }

    /** 上游 {@code m_118393_}（{@code getV(double)}）。 */
    @Override
    public float method_4570(double v) {
        return (float) v / 16;
    }
}
