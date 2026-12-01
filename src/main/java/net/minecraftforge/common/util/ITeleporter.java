package net.minecraftforge.common.util;

import java.util.function.Function;
import net.minecraft.class_1297;
import net.minecraft.class_1946;
import net.minecraft.class_243;
import net.minecraft.class_3218;
import net.minecraft.class_3222;
import net.minecraft.class_5454;

/**
 * 跨维度传送的扩展点（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名接口；
 * 四个默认方法按 {@code javap -p -c} 实现）。
 *
 * <p>默认语义：
 * <ul>
 *   <li>{@link #placeEntity}：把 {@code reposition} 以 {@code true} 求值（上游 {@code iconst_1}），
 *       也就是「沿用原版的重定位」；</li>
 *   <li>{@link #getPortalInfo}：{@code isVanilla()} 为真时用传入的默认实现；否则给
 *       「原坐标、零速度、朝向不变」的 {@code PortalInfo}（上游同一条构造器调用）；</li>
 *   <li>{@link #isVanilla}：判据是 {@code getClass() == PortalForcer.class}——**比精确类**，
 *       不是 {@code instanceof}，所以它的子类会被判成非原版；</li>
 *   <li>{@link #playTeleportSound}：默认 {@code true}。</li>
 * </ul>
 */
public interface ITeleporter {

    default class_1297 placeEntity(
            class_1297 entity,
            class_3218 currentLevel,
            class_3218 destLevel,
            float yaw,
            Function<Boolean, class_1297> repositionEntity) {
        return repositionEntity.apply(true);
    }

    default class_5454 getPortalInfo(
            class_1297 entity,
            class_3218 destLevel,
            Function<class_3218, class_5454> defaultPortalInfo) {
        if (isVanilla()) {
            return defaultPortalInfo.apply(destLevel);
        }
        return new class_5454(
                entity.method_19538(), class_243.field_1353, entity.method_36454(), entity.method_36455());
    }

    default boolean isVanilla() {
        return (Class<?>) getClass() == class_1946.class;
    }

    default boolean playTeleportSound(class_3222 player, class_3218 sourceLevel, class_3218 destLevel) {
        return true;
    }
}
