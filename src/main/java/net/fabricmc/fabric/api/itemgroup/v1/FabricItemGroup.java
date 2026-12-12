package net.fabricmc.fabric.api.itemgroup.v1;

import net.fabricmc.fabric.impl.itemgroup.FabricItemGroupBuilderImpl;
import net.minecraft.class_1761;

/**
 * 上游 {@code fabric-item-group-api-v1 4.0.12+1802ada577}（Minecraft 1.20.1）的 {@code FabricItemGroup}。
 *
 * <p><b>依据</b>：{@code fabric-item-group-api-v1-4.0.12+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}：{@code final class}、私有构造器、一个静态方法 {@code builder()}；
 * 其字节码是 {@code new FabricItemGroupBuilderImpl()}。
 *
 * <h2>对齐情况：唯一的成员已实现</h2>
 *
 * <p>{@link #builder()} 返回 {@link FabricItemGroupBuilderImpl}——与上游同一个形态（上游也是把这个实现类
 * 当作公开方法的返回值，类本身在 {@code impl} 包）。那个实现类的行为逐条按字节码移植，见它的 javadoc。
 *
 * <p><b>为什么不直接返回原版的 {@code ItemGroup.Builder}</b>：上游这一层多做了两件事——
 * 记「有没有设过显示名」，以及在没有显示名时于 {@code build()} 抛出
 * {@code IllegalStateException("No display name set for ItemGroup")}。原版不拦，会造出一个没有名字的创造模式页签。
 */
public final class FabricItemGroup {

    private FabricItemGroup() {
    }

    /** 一个新的物品组 builder（上游字节码原样：{@code new FabricItemGroupBuilderImpl()}）。 */
    public static class_1761.class_7913 builder() {
        return new FabricItemGroupBuilderImpl();
    }
}
