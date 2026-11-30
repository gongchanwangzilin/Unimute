package net.minecraftforge.client.extensions.common;

import net.minecraft.class_1294;
import net.minecraft.class_1297;
import net.minecraft.class_1309;
import net.minecraft.class_1890;
import net.minecraft.class_1937;
import net.minecraft.class_2246;
import net.minecraft.class_2248;
import net.minecraft.class_2338;
import net.minecraft.class_239;
import net.minecraft.class_2680;
import net.minecraft.class_3486;
import net.minecraft.class_3610;
import net.minecraft.class_4538;
import net.minecraft.class_638;
import net.minecraft.class_702;
import org.joml.Vector3d;

/**
 * {@code Block} 的客户端扩展（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.extensions.common.IClientBlockExtensions}）。
 *
 * <p>语料里只有 {@code of(BlockState)} 与 {@code addHitEffects} 出现在方法体里（各 1），其余成员是签面色；
 * 但**所有 default 都按上游的返回值实现**——语料没用到不等于可以回假值，见项目口径
 * 「垫片公开面按上游保留，不按语料引用面裁剪」。
 *
 * <p>上游原文（{@code forge-1.20.1-47.4.28-sources.jar}）逐条抄在方法注释里。
 *
 * <p><b>类型用 intermediary 名</b>（{@code class_2680} = {@code BlockState}，{@code class_702} =
 * {@code ParticleEngine} …）：模组字节码描述符里就是它们。
 */
public interface IClientBlockExtensions {

    /** 「没有扩展」的实例。上游：{@code new IClientBlockExtensions() { }}。 */
    IClientBlockExtensions DEFAULT = new IClientBlockExtensions() {};

    /** 上游：{@code of(state.m_60734_())}。 */
    static IClientBlockExtensions of(class_2680 state) {
        return of(state.method_26204());
    }

    /** 上游：{@code block.getRenderPropertiesInternal() instanceof IClientBlockExtensions e ? e : DEFAULT}。 */
    static IClientBlockExtensions of(class_2248 block) {
        IClientBlockExtensions extension = ClientExtensionsLookup.extensionOf(block, IClientBlockExtensions.class);
        return extension != null ? extension : DEFAULT;
    }

    /** 上游 default：{@code return false;}（不接管挖掘命中粒子）。 */
    default boolean addHitEffects(class_2680 state, class_1937 level, class_239 target, class_702 manager) {
        return false;
    }

    /** 上游 default：{@code return !state.m_245147_();}（空气不产生破坏粒子）。 */
    default boolean addDestroyEffects(class_2680 state, class_1937 level, class_2338 pos, class_702 manager) {
        return !state.method_26215();
    }

    /**
     * 上游 default（“NOT CURRENTLY IMPLEMENTED” 在原注释里，但方法体是真的）：
     * <pre>
     * FluidState fluidState = level.m_6425_(pos);
     * if (fluidState.m_205070_(FluidTags.WATER)) {
     *     float f12 = 0.0F;
     *     if (entity instanceof LivingEntity ent) {
     *         f12 = EnchantmentHelper.m_44918_(ent) * 0.2F;
     *         if (ent.m_21023_(MobEffects.DARKNESS)) f12 = f12 * 0.3F + 0.6F;
     *     }
     *     return new Vector3d(0.02F + f12, 0.02F + f12, 0.2F + f12);
     * } else if (fluidState.m_205070_(FluidTags.LAVA)) {
     *     return new Vector3d(0.6F, 0.1F, 0.0F);
     * }
     * return originalColor;
     * </pre>
     */
    default Vector3d getFogColor(class_2680 state, class_4538 level, class_2338 pos, class_1297 entity,
            Vector3d originalColor, float partialTick) {
        class_3610 fluidState = level.method_8316(pos);
        if (fluidState.method_15767(class_3486.field_15517)) {
            float f12 = 0.0F;
            if (entity instanceof class_1309 ent) {
                f12 = class_1890.method_8211(ent) * 0.2F;
                if (ent.method_6059(class_1294.field_38092)) {
                    f12 = f12 * 0.3F + 0.6F;
                }
            }
            return new Vector3d(0.02F + f12, 0.02F + f12, 0.2F + f12);
        }
        if (fluidState.method_15767(class_3486.field_15518)) {
            return new Vector3d(0.6F, 0.1F, 0.0F);
        }
        return originalColor;
    }

    /** 上游 default：{@code return !state.m_60713_(Blocks.f_50440_);}（刷怪笼的破坏粒子不染色）。 */
    default boolean areBreakingParticlesTinted(class_2680 state, class_638 level, class_2338 pos) {
        return !state.method_27852(class_2246.field_10260);
    }
}
