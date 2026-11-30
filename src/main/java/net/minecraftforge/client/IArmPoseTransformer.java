package net.minecraftforge.client;

import net.minecraft.class_1306;
import net.minecraft.class_1309;
import net.minecraft.class_572;

/**
 * 自定义手臂姿态的变换函数（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.IArmPoseTransformer}）。
 *
 * <p>上游原文：{@code @FunctionalInterface void applyTransform(HumanoidModel<?>, LivingEntity, HumanoidArm)}，
 * 由模组交给 {@code HumanoidModel.ArmPose.create(...)}，在姿态生效时逐帧调用。
 * 语料在签名里用到这个类型 1 次（模组 lambda 的类型就是它）。
 *
 * <p>注意：原版 {@code class_572$class_573}（{@code ArmPose} 枚举）**没有** {@code create(...)} 这个静态方法，
 * 那是 Forge 注入的；所以「模组拿这个 transformer 造出 ArmPose」这一步目前走不通，
 * 那段缺口在 {@code ArmPose} 一侧，不在本接口——本接口本身是完好的。
 */
@FunctionalInterface
public interface IArmPoseTransformer {

    void applyTransform(class_572<?> model, class_1309 entity, class_1306 arm);
}
