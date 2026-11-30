package net.minecraftforge.client.model;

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
import net.minecraft.class_4696;
import net.minecraft.class_5819;
import net.minecraft.class_777;
import net.minecraft.class_806;
import net.minecraft.class_809;
import net.minecraft.class_811;
import net.minecraftforge.client.ChunkRenderTypeSet;
import net.minecraftforge.client.model.data.ModelData;

/**
 * 把全部操作转交给被包住的模型的包装器（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.model.BakedModelWrapper}）。
 *
 * <p>模组几乎只用一种用法：{@code new BakedModelWrapper<BakedModel>(model) { ... 只覆写几条 ... }}。
 * 所以**构造器与逐条转交必须是真值**（语料在签名里用到它 7 次，在方法体里 new 它）；
 * 缺一条转交，被覆写的模型在那个方向上就返回 {@code null}/默认，画出来是残缺的。
 *
 * <p>上游原文（{@code forge-1.20.1-47.4.28-sources.jar}）逐条抄在方法上：
 * 原版 {@code BakedModel} 的 8 条接口方法用 intermediary 名（模组字节码里就是这些）。
 *
 * <p><b>Forge 加到 {@code BakedModel} 接口上的那几条（{@code getQuads} 五参、{@code getModelData}、
 * {@code getRenderTypes}×2、{@code getRenderPasses}、{@code getParticleIcon(ModelData)}、两条
 * {@code useAmbientOcclusion}、{@code applyTransform}）在我们宿主的 {@code class_1087} 上不存在</b>
 * （它们的默认实现是 Forge 的接口补丁）。所以转交只能走
 * {@link ForgeBakedModelCalls}：内部模型真的实现了就调它（与上游一致）；没实现就按上游接口的**默认实现**算——
 * 五参 {@code getQuads}→三参、{@code getModelData}→返回传入值、{@code getParticleIcon(ModelData)}→无参、
 * {@code getRenderPasses}→只有自己、两条 {@code getRenderTypes}→该状态的区块层 / 该物品的渲染类型、
 * {@code applyTransform}→套变换后返回自身。每条默认值都照上游那一行，不是我们编的。
 */
public abstract class BakedModelWrapper<T extends class_1087> implements class_1087 {

    protected final T originalModel;

    public BakedModelWrapper(T originalModel) {
        this.originalModel = originalModel;
    }

    /** 上游 {@code m_213637_}：原版那条取方列表。 */
    @Override
    public List<class_777> method_4707(class_2680 state, class_2350 side, class_5819 rand) {
        return originalModel.method_4707(state, side, rand);
    }

    /** 上游 {@code m_7541_}（{@code useAmbientOcclusion()}）。 */
    @Override
    public boolean method_4708() {
        return originalModel.method_4708();
    }

    /** 上游 {@code useAmbientOcclusion(BlockState)}：转交，内部模型没实现时走无参那条（接口默认）。 */
    public boolean useAmbientOcclusion(class_2680 state) {
        Object delegated = ForgeBakedModelCalls.call(originalModel, "useAmbientOcclusion",
                new Class<?>[]{class_2680.class}, state);
        return delegated == ForgeBakedModelCalls.ABSENT ? originalModel.method_4708() : (Boolean) delegated;
    }

    /** 上游 {@code useAmbientOcclusion(BlockState, RenderType)}：同上。 */
    public boolean useAmbientOcclusion(class_2680 state, class_1921 renderType) {
        Object delegated = ForgeBakedModelCalls.call(originalModel, "useAmbientOcclusion",
                new Class<?>[]{class_2680.class, class_1921.class}, state, renderType);
        return delegated == ForgeBakedModelCalls.ABSENT ? originalModel.method_4708() : (Boolean) delegated;
    }

    /** 上游 {@code m_7539_}（{@code isGui3d()}）。 */
    @Override
    public boolean method_4712() {
        return originalModel.method_4712();
    }

    /** 上游 {@code m_7547_}（{@code usesBlockLight()}）。 */
    @Override
    public boolean method_24304() {
        return originalModel.method_24304();
    }

    /** 上游 {@code m_7521_}（{@code isCustomRenderer()}）。 */
    @Override
    public boolean method_4713() {
        return originalModel.method_4713();
    }

    /** 上游 {@code m_6160_}（{@code getParticleIcon()}）。 */
    @Override
    public class_1058 method_4711() {
        return originalModel.method_4711();
    }

    /** 上游 {@code m_7442_}（{@code getTransforms()}）。 */
    @Override
    public class_809 method_4709() {
        return originalModel.method_4709();
    }

    /** 上游 {@code m_7343_}（{@code getOverrides()}）。 */
    @Override
    public class_806 method_4710() {
        return originalModel.method_4710();
    }

    /** 上游 {@code applyTransform(...)}：转交；没实现时按接口默认——取该上下文的变换左乘后返回自身。 */
    public class_1087 applyTransform(class_811 cameraTransformType, class_4587 poseStack, boolean applyLeftHandTransform) {
        Object delegated = ForgeBakedModelCalls.call(originalModel, "applyTransform",
                new Class<?>[]{class_811.class, class_4587.class, boolean.class},
                cameraTransformType, poseStack, applyLeftHandTransform);
        if (delegated != ForgeBakedModelCalls.ABSENT) {
            return (class_1087) delegated;
        }
        originalModel.method_4709().method_3503(cameraTransformType).method_23075(applyLeftHandTransform, poseStack);
        return this;
    }

    /** 上游 {@code getParticleIcon(ModelData)}：转交；没实现时按接口默认（无参那条）。 */
    public class_1058 getParticleIcon(ModelData data) {
        Object delegated = ForgeBakedModelCalls.call(originalModel, "getParticleIcon",
                new Class<?>[]{ModelData.class}, data);
        return delegated == ForgeBakedModelCalls.ABSENT ? originalModel.method_4711() : (class_1058) delegated;
    }

    /** 上游 {@code getQuads} 五参：转交；没实现时按接口默认（忽略额外数据与渲染类型，走原版三参）。 */
    @SuppressWarnings("unchecked")
    public List<class_777> getQuads(class_2680 state, class_2350 side, class_5819 rand, ModelData extraData,
            class_1921 renderType) {
        Object delegated = ForgeBakedModelCalls.call(originalModel, "getQuads",
                new Class<?>[]{class_2680.class, class_2350.class, class_5819.class, ModelData.class, class_1921.class},
                state, side, rand, extraData, renderType);
        return delegated == ForgeBakedModelCalls.ABSENT
                ? originalModel.method_4707(state, side, rand)
                : (List<class_777>) delegated;
    }

    /** 上游 {@code getModelData(...)}：转交；没实现时按接口默认（把传进来的那份原样返回）。 */
    public ModelData getModelData(class_1920 level, class_2338 pos, class_2680 state, ModelData modelData) {
        Object delegated = ForgeBakedModelCalls.call(originalModel, "getModelData",
                new Class<?>[]{class_1920.class, class_2338.class, class_2680.class, ModelData.class},
                level, pos, state, modelData);
        return delegated == ForgeBakedModelCalls.ABSENT ? modelData : (ModelData) delegated;
    }

    /** 上游 {@code getRenderTypes(BlockState, RandomSource, ModelData)}：没实现时按接口默认（主状态的区块层）。 */
    public ChunkRenderTypeSet getRenderTypes(class_2680 state, class_5819 rand, ModelData data) {
        Object delegated = ForgeBakedModelCalls.call(originalModel, "getRenderTypes",
                new Class<?>[]{class_2680.class, class_5819.class, ModelData.class}, state, rand, data);
        return delegated == ForgeBakedModelCalls.ABSENT
                ? ChunkRenderTypeSet.of(class_4696.method_23679(state))
                : (ChunkRenderTypeSet) delegated;
    }

    /** 上游 {@code getRenderTypes(ItemStack, boolean)}：没实现时按接口默认（该物品的渲染类型单元素表）。 */
    @SuppressWarnings("unchecked")
    public List<class_1921> getRenderTypes(class_1799 itemStack, boolean fabulous) {
        Object delegated = ForgeBakedModelCalls.call(originalModel, "getRenderTypes",
                new Class<?>[]{class_1799.class, boolean.class}, itemStack, fabulous);
        return delegated == ForgeBakedModelCalls.ABSENT
                ? List.of(class_4696.method_23678(itemStack, fabulous))
                : (List<class_1921>) delegated;
    }

    /** 上游 {@code getRenderPasses(ItemStack, boolean)}：没实现时按接口默认（只有自己一层）。 */
    @SuppressWarnings("unchecked")
    public List<class_1087> getRenderPasses(class_1799 itemStack, boolean fabulous) {
        Object delegated = ForgeBakedModelCalls.call(originalModel, "getRenderPasses",
                new Class<?>[]{class_1799.class, boolean.class}, itemStack, fabulous);
        return delegated == ForgeBakedModelCalls.ABSENT
                ? List.of(this)
                : (List<class_1087>) delegated;
    }
}
