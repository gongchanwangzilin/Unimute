package net.minecraftforge.common;

import java.util.Collections;
import java.util.List;
import net.minecraft.class_1657;
import net.minecraft.class_1799;
import net.minecraft.class_1937;
import net.minecraft.class_2338;

/**
 * 可被剪刀剪的方块/实体的接口（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名接口，
 * 两个默认实现按 {@code javap -p -c} 的返回值抄下来：{@code isShearable} 默认 {@code true}、
 * {@code onSheared} 默认空表）。
 *
 * <p>参数顺序也照抄：{@code onSheared(Player, ItemStack, Level, BlockPos, int)}——上游是
 * 「谁剪的、用什么剪的、在哪剪的、掉几份」。很多模组按位置传参，顺序错一位就编译得上、运行期语义反了。
 */
public interface IForgeShearable {

    /** 默认认为可剪（上游 {@code return true}）；方块自己覆写来排除状态。 */
    default boolean isShearable(class_1799 item, class_1937 level, class_2338 pos) {
        return true;
    }

    /** 剪下来的掉落（上游默认空表）；{@code fortune} 是时运等级。 */
    default List<class_1799> onSheared(
            class_1657 player, class_1799 item, class_1937 level, class_2338 pos, int fortune) {
        return Collections.emptyList();
    }
}
