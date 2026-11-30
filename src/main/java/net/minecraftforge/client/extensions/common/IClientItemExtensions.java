package net.minecraftforge.client.extensions.common;

import net.minecraft.class_1268;
import net.minecraft.class_1304;
import net.minecraft.class_1306;
import net.minecraft.class_1309;
import net.minecraft.class_1657;
import net.minecraft.class_1792;
import net.minecraft.class_1799;
import net.minecraft.class_310;
import net.minecraft.class_327;
import net.minecraft.class_4587;
import net.minecraft.class_572;
import net.minecraft.class_746;
import net.minecraft.class_756;
import net.minecraft.class_3879;

/**
 * {@code Item} 的客户端扩展（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.extensions.common.IClientItemExtensions}）。
 *
 * <p>上游是「一个接口 + 一组 default + 一个 {@code DEFAULT} 匿名实例」，语料在**方法体**里摸它 35 次
 * （{@code of(ItemStack)} 3、{@code getCustomRenderer} 5、{@code getHumanoidArmorModel} 3、
 * {@code getGenericArmorModel}/{@code getFont}/{@code getArmPose}/{@code applyForgeHandTransform}/
 * {@code renderHelmetOverlay} 各 1），所以这些 default **必须逐条按上游的返回值**——它们的返回值就是语义：
 * 「不知道就回 null/原模型/false」。
 *
 * <p><b>上游原文</b>（{@code forge-1.20.1-47.4.28-sources.jar}）逐个成员抄在各自的方法注释里。
 *
 * <p><b>取实例的路径</b>见 {@link ClientExtensionsLookup}：上游靠注入到 {@code Item} 上的
 * {@code getRenderPropertiesInternal()}，我们改走模组自己覆写的 {@code initializeClient(Consumer)}。
 *
 * <p><b>与上游的一处差别（写在这里而不是埋在代码里）</b>：{@code getGenericArmorModel} 在「模组换了模型」时
 * 上游会调 {@code ForgeHooksClient.copyModelProperties(original, replacement)}——那句是
 * {@code original.m_102872_(replacement)} 加上抄 7 个模型部件的 {@code xRot}。原版 1.20.1 没有
 * {@code m_102872_}（Forge 注入的 {@code copyFrom}），只有 {@code method_2818 copyPropertiesTo}
 * （方向相同：把 original 的属性写进 replacement），所以我们用它 + 抄那 7 个 {@code field_3654}。
 * 两段合起来与上游那句的方法体逐字段一致。
 */
public interface IClientItemExtensions {

    /** 「没有扩展」的实例。上游就是 {@code new IClientItemExtensions() { }}；模组会拿 {@code ==} 比它。 */
    IClientItemExtensions DEFAULT = new IClientItemExtensions() {};

    /** 上游：{@code of(stack.m_41720_())}。 */
    static IClientItemExtensions of(class_1799 stack) {
        return of(stack.method_7909());
    }

    /** 上游：{@code item.getRenderPropertiesInternal() instanceof IClientItemExtensions e ? e : DEFAULT}。 */
    static IClientItemExtensions of(class_1792 item) {
        IClientItemExtensions extension = ClientExtensionsLookup.extensionOf(item, IClientItemExtensions.class);
        return extension != null ? extension : DEFAULT;
    }

    /** 上游 default：{@code return null;}（用默认字体）。 */
    default class_327 getFont(class_1799 stack, FontContext context) {
        return null;
    }

    /** 上游 default：{@code return null;}（不换手臂姿态）。 */
    default class_572.class_573 getArmPose(class_1309 entityLiving, class_1268 hand, class_1799 itemStack) {
        return null;
    }

    /** 上游 default：{@code return false;}（不接管手部变换）。 */
    default boolean applyForgeHandTransform(class_4587 poseStack, class_746 player, class_1306 arm,
            class_1799 itemInHand, float partialTick, float equipProcess, float swingProcess) {
        return false;
    }

    /** 上游 default：{@code return original;}。 */
    default class_572<?> getHumanoidArmorModel(class_1309 livingEntity, class_1799 itemStack,
            class_1304 equipmentSlot, class_572<?> original) {
        return original;
    }

    /**
     * 上游 default：
     * <pre>
     * HumanoidModel&lt;?&gt; replacement = getHumanoidArmorModel(...);
     * if (replacement != original) { ForgeHooksClient.copyModelProperties(original, replacement); return replacement; }
     * return original;
     * </pre>
     * 复制步骤按 {@link #copyModelProperties} 落地（见类注释的差别说明）。
     */
    default class_3879 getGenericArmorModel(class_1309 livingEntity, class_1799 itemStack,
            class_1304 equipmentSlot, class_572<?> original) {
        class_572<?> replacement = getHumanoidArmorModel(livingEntity, itemStack, equipmentSlot, original);
        if (replacement != original) {
            copyModelProperties(original, replacement);
            return replacement;
        }
        return original;
    }

    /** 上游 default：空方法体（头盔遮罩，南瓜那种）。 */
    default void renderHelmetOverlay(class_1799 stack, class_1657 player, int width, int height, float partialTick) {
    }

    /**
     * 上游 default：{@code Minecraft.m_91087_().m_91291_().getBlockEntityRenderer()}。
     *
     * <p>原版没有那个 getter，取的是 {@code ItemRenderer} 里同一个字段，见
     * {@link ClientExtensionsLookup#blockEntityWithoutLevelRenderer}。
     */
    default class_756 getCustomRenderer() {
        return ClientExtensionsLookup.blockEntityWithoutLevelRenderer(class_310.method_1551().method_1480());
    }

    /** 上游：{@code original.m_102872_(replacement)} + 抄 7 个模型部件的 {@code xRot}（{@code field_3654}）。 */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void copyModelProperties(class_572<?> original, class_572<?> replacement) {
        ((class_572) original).method_2818((class_572) replacement);
        replacement.field_3398.field_3654 = original.field_3398.field_3654;
        replacement.field_3394.field_3654 = original.field_3394.field_3654;
        replacement.field_3391.field_3654 = original.field_3391.field_3654;
        replacement.field_3401.field_3654 = original.field_3401.field_3654;
        replacement.field_27433.field_3654 = original.field_27433.field_3654;
        replacement.field_3392.field_3654 = original.field_3392.field_3654;
        replacement.field_3397.field_3654 = original.field_3397.field_3654;
    }

    /** 字体用在哪：上游同名嵌套枚举，三个值都在语料里作为类型出现。 */
    enum FontContext {
        /** 物品数量角标。 */
        ITEM_COUNT,
        /** 工具提示里的文本。 */
        TOOLTIP,
        /** 快捷栏上方的物品名。 */
        SELECTED_ITEM_NAME
    }
}
