package net.minecraftforge.client.extensions.common;

import net.minecraft.class_1920;
import net.minecraft.class_2338;
import net.minecraft.class_2960;
import net.minecraft.class_310;
import net.minecraft.class_3610;
import net.minecraft.class_3611;
import net.minecraft.class_4184;
import net.minecraft.class_4587;
import net.minecraft.class_638;
import net.minecraft.class_6854;
import net.minecraft.class_758;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidType;
import org.joml.Vector3f;

/**
 * {@code FluidType} 的客户端扩展（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.extensions.common.IClientFluidTypeExtensions}）。
 *
 * <p>语料在方法体/构造器里摸它 11 次：{@code getTintColor()} 2 + {@code getStillTexture()} 2 +
 * {@code of(Fluid)} 7 + {@code of(FluidState)} 3 + {@code of(FluidType)} 1（多行合计）；
 * {@code getStillTexture(FluidStack)} 与 {@code getTintColor(FluidStack)} 出现在**构造器**里。
 * 所以这些 default 的返回值就是语义，必须逐条按上游（默认树液呈白色 0xFFFFFFFF、纹理默认 null）。
 *
 * <p>上游原文（{@code forge-1.20.1-47.4.28-sources.jar}）逐条抄在方法注释里。
 *
 * <p><b>{@code of(...)} 三级链与我们的差别</b>：上游是
 * {@code FluidState#getFluidType()} → {@code Fluid#getFluidType()} → {@code FluidType#getRenderPropertiesInternal()}，
 * 前两个是 Forge 注入到原版类上的，我们的 {@code class_3610}/{@code class_3611} 没有。这里先按实例反射找
 * {@code getFluidType()}（模组自己声明过就用它），找不到就在 {@code of(FluidState)} 上退回
 * {@code state.method_15772()}（原版 {@code getType()}，与上游注入的实现同一条链）；
 * {@code of(Fluid)} 上没有原版替代路径，所以**留一次痕**再回 {@code DEFAULT}——那一段的后果是
 * 「模组的流体仍然渲染成原版默认外观」，不是崩溃，但也不能当没发生。
 */
public interface IClientFluidTypeExtensions {

    /** 「没有扩展」的实例。上游：{@code new IClientFluidTypeExtensions() { }}。 */
    IClientFluidTypeExtensions DEFAULT = new IClientFluidTypeExtensions() {};

    /** 上游：{@code of(state.getFluidType())}；我们退回 {@code state.method_15772()}（原版 getType）。 */
    static IClientFluidTypeExtensions of(class_3610 state) {
        Object type = ClientExtensionsLookup.invokeNoArg(state, "getFluidType");
        if (type instanceof FluidType fluidType) {
            return of(fluidType);
        }
        return of(state.method_15772());
    }

    /** 上游：{@code of(fluid.getFluidType())}。原版没有这条链，见类注释。 */
    static IClientFluidTypeExtensions of(class_3611 fluid) {
        Object type = ClientExtensionsLookup.invokeNoArg(fluid, "getFluidType");
        if (type instanceof FluidType fluidType) {
            return of(fluidType);
        }
        ClientExtensionsLookup.gapOnce("IClientFluidTypeExtensions#of(Fluid)",
                "CLIENT_EXTENSION_UNRESOLVED: IClientFluidTypeExtensions#of(Fluid) —— 取不到 "
                        + fluid.getClass().getName() + " 对应的 FluidType（上游靠注入到原版 Fluid 上的 "
                        + "getFluidType()；我们没有那条注册表映射），本次回 DEFAULT");
        return DEFAULT;
    }

    /** 上游：{@code type.getRenderPropertiesInternal() instanceof ... ? props : DEFAULT}。 */
    static IClientFluidTypeExtensions of(FluidType type) {
        IClientFluidTypeExtensions extension = ClientExtensionsLookup.extensionOf(type, IClientFluidTypeExtensions.class);
        return extension != null ? extension : DEFAULT;
    }

    /* —— 无参访问器（上游默认值就是这些） —— */

    /** 上游 default：{@code return 0xFFFFFFFF;}（白色，不染色）。 */
    default int getTintColor() {
        return 0xFFFFFFFF;
    }

    /** 上游 default：{@code return null;}。 */
    default class_2960 getStillTexture() {
        return null;
    }

    /** 上游 default：{@code return null;}。 */
    default class_2960 getFlowingTexture() {
        return null;
    }

    /** 上游 default：{@code return null;}。 */
    default class_2960 getOverlayTexture() {
        return null;
    }

    /** 上游 default：{@code return null;}。 */
    default class_2960 getRenderOverlayTexture(class_310 mc) {
        return null;
    }

    /**
     * 上游 default：{@code if (getRenderOverlayTexture(mc) != null) ScreenEffectRenderer.renderFluid(...)}。
     *
     * <p><b>未实现，调用即抛</b>：{@code ScreenEffectRenderer#renderFluid} 是 Forge 注入到原版
     * {@code class_754} 上的静态方法，我们没有它；用原版 {@code renderWater} 顶替会画出另一种东西。
     * 语料从未调用这条（{@code phase=-}），所以这里选择响亮失败而不是画错。
     */
    default void renderOverlay(class_310 mc, class_4587 poseStack) {
        throw new UnsupportedOperationException(
                "CLIENT_EXTENSION_UNIMPLEMENTED: IClientFluidTypeExtensions#renderOverlay —— 上游走 Forge 注入的 "
                        + "ScreenEffectRenderer#renderFluid，本宿主没有这条渲染路径（getRenderOverlayTexture="
                        + getRenderOverlayTexture(mc) + "）");
    }

    /** 上游 default：{@code return fluidFogColor;}。 */
    default Vector3f modifyFogColor(class_4184 camera, float partialTick, class_638 level, int renderDistance,
            float darkenWorldAmount, Vector3f fluidFogColor) {
        return fluidFogColor;
    }

    /** 上游 default：空方法体。 */
    default void modifyFogRender(class_4184 camera, class_758.class_4596 mode, float renderDistance,
            float partialTick, float nearDistance, float farDistance, class_6854 shape) {
    }

    /* —— 按方块状态取的访问器：上游都直接委派到无参版本 —— */

    default class_2960 getStillTexture(class_3610 state, class_1920 getter, class_2338 pos) {
        return this.getStillTexture();
    }

    default class_2960 getFlowingTexture(class_3610 state, class_1920 getter, class_2338 pos) {
        return this.getFlowingTexture();
    }

    default class_2960 getOverlayTexture(class_3610 state, class_1920 getter, class_2338 pos) {
        return this.getOverlayTexture();
    }

    default int getTintColor(class_3610 state, class_1920 getter, class_2338 pos) {
        return this.getTintColor();
    }

    /* —— 按流体堆取的访问器：同样委派（语料在构造器里用前两条） —— */

    default int getTintColor(FluidStack stack) {
        return this.getTintColor();
    }

    default class_2960 getStillTexture(FluidStack stack) {
        return this.getStillTexture();
    }

    default class_2960 getFlowingTexture(FluidStack stack) {
        return this.getFlowingTexture();
    }

    default class_2960 getOverlayTexture(FluidStack stack) {
        return this.getOverlayTexture();
    }
}
