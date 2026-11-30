package net.minecraftforge.client.extensions;

import java.util.List;
import net.minecraft.class_1058;
import net.minecraft.class_1087;
import net.minecraft.class_1799;
import net.minecraft.class_1920;
import net.minecraft.class_1921;
import net.minecraft.class_2338;
import net.minecraft.class_2350;
import net.minecraft.class_2680;
import net.minecraft.class_4587;
import net.minecraft.class_5819;
import net.minecraft.class_777;
import net.minecraft.class_811;
import net.minecraftforge.client.ChunkRenderTypeSet;
import net.minecraftforge.client.model.data.ModelData;

/**
 * {@code BakedModel} 的扩展接口（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.extensions.IForgeBakedModel}）。
 *
 * <p><b>它为什么重要</b>：这 9 个成员就是 Forge 加到原版 {@code class_1087} 上的那一族（额外模型数据、
 * 五参 {@code getQuads}、渲染层查询、渲染通道）。我们宿主的 {@code class_1087} 没有它们，
 * 所以模组只能靠 {@code instanceof IForgeBakedModel} 拿到。
 *
 * <p>上游原文逐个照抄，能落地的都落地了（全部是对原版成员的直接委派）：
 * <ul>
 *   <li>{@code useAmbientOcclusion(BlockState)} → {@code m_7541_}（{@code method_4708}），
 *       两参那条再转一手给单参那条；</li>
 *   <li>{@code getParticleIcon(ModelData)} → {@code m_6160_}（{@code method_4711}）；</li>
 *   <li>{@code getModelData(...)} → 接口默认返回传入的 {@code modelData}；</li>
 *   <li>{@code getQuads} 五参 → 三参 {@code m_213637_}（{@code method_4707}）；</li>
 *   <li>{@code applyTransform} → 取该上下文的 {@code ItemTransform} 后套变换并返回自身；</li>
 *   <li>{@code getRenderPasses} → {@code List.of(self())}。</li>
 * </ul>
 *
 * <p><b>两条未实现（抛）</b>：两个 {@code getRenderTypes} 的上游默认值分别走
 * {@code ItemBlockRenderTypes.getRenderLayers(state)} 与 {@code RenderTypeHelper.getFallbackItemRenderType(...)}，
 * 两者都是 Forge 自带、本仓没有的静态入口；原版 {@code class_4696} 只有
 * {@code getRenderType}/{@code getChunkRenderType}，语义不等价（前者是物品渲染类型、后者不含分层判定），
 * 拿它们冒充会让渲染层判断错而无人发现。
 */
public interface IForgeBakedModel {

    default List<class_777> getQuads(class_2680 state, class_2350 side, class_5819 rand, ModelData data,
            class_1921 renderType) {
        return ((class_1087) this).method_4707(state, side, rand);
    }

    default boolean useAmbientOcclusion(class_2680 state) {
        return ((class_1087) this).method_4708();
    }

    default boolean useAmbientOcclusion(class_2680 state, class_1921 renderType) {
        return useAmbientOcclusion(state);
    }

    default class_1087 applyTransform(class_811 transformType, class_4587 poseStack, boolean applyLeftHandTransform) {
        class_1087 self = (class_1087) this;
        self.method_4709().method_3503(transformType).method_23075(applyLeftHandTransform, poseStack);
        return self;
    }

    default ModelData getModelData(class_1920 level, class_2338 pos, class_2680 state, ModelData modelData) {
        return modelData;
    }

    default class_1058 getParticleIcon(ModelData data) {
        return ((class_1087) this).method_4711();
    }

    default ChunkRenderTypeSet getRenderTypes(class_2680 state, class_5819 rand, ModelData data) {
        throw new UnsupportedOperationException(
                "CLIENT_EXTENSION_UNIMPLEMENTED: IForgeBakedModel#getRenderTypes(BlockState,RandomSource,ModelData)"
                        + " —— 上游默认值走 ItemBlockRenderTypes.getRenderLayers(state)（Forge 自带静态入口，本仓没有），"
                        + "不拿原版 getChunkRenderType 冒充（语义不等价）");
    }

    default List<class_1921> getRenderTypes(class_1799 itemStack, boolean fabulous) {
        throw new UnsupportedOperationException(
                "CLIENT_EXTENSION_UNIMPLEMENTED: IForgeBakedModel#getRenderTypes(ItemStack,boolean)"
                        + " —— 上游默认值走 RenderTypeHelper.getFallbackItemRenderType(...)（Forge 自带，本仓没有）");
    }

    default List<class_1087> getRenderPasses(class_1799 itemStack, boolean fabulous) {
        return List.of((class_1087) this);
    }
}
