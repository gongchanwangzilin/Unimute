package net.minecraftforge.items.wrapper;

import net.minecraft.class_1661;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.items.wrapper.PlayerInvWrapper}：
 * 玩家背包**整体**（主区 36 + 护甲 4 + 副手 1 = 41 槽）拼成一条连续槽序列。
 *
 * <p>没有自己的成员：三段的顺序、下标平移全由 {@link CombinedInvWrapper} 负责，
 * 这里只是把 {@link PlayerMainInvWrapper}、{@link PlayerArmorInvWrapper}、
 * {@link PlayerOffhandInvWrapper} 按上游的顺序接起来。**顺序是契约**——
 * 模组按 {@code slot} 定位主区/护甲/副手，接反了会把头盔塞进背包主区。
 *
 * <p><b>已核的名字</b>：{@code Inventory}=`class_1661`，无其它遗留成员名。
 *
 * <p><b>没做的</b>：无。
 */
public class PlayerInvWrapper extends CombinedInvWrapper {

    public PlayerInvWrapper(class_1661 inv) {
        super(new PlayerMainInvWrapper(inv), new PlayerArmorInvWrapper(inv), new PlayerOffhandInvWrapper(inv));
    }
}
