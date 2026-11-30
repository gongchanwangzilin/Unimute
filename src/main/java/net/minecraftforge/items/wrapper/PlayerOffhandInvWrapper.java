package net.minecraftforge.items.wrapper;

import net.minecraft.class_1661;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.items.wrapper.PlayerOffhandInvWrapper}：
 * 玩家背包的**副手区**（{@code Inventory#offhand}，1 个槽），是 {@link RangedWrapper} 的一段。
 *
 * <p>没有自己的成员——起止下标在构造里算好，其余全交给 {@link RangedWrapper}：
 * 起点 = 主区 36 + 护甲 4 = 40，终点 = 41。所以它在 {@link PlayerInvWrapper} 里是最后一个槽。
 *
 * <p><b>已核的名字</b>：{@code Inventory}=`class_1661`，{@code items}=`field_7547`、
 * {@code armor}=`field_7548`、{@code offhand}=`field_7544`（{@code javap} 与
 * {@code mojmap-intermediary-a577a487} 两两对齐；这三个字段名容易抄错，逐个核过）。
 *
 * <p><b>没做的</b>：无。
 */
public class PlayerOffhandInvWrapper extends RangedWrapper {

    public PlayerOffhandInvWrapper(class_1661 inv) {
        super(new InvWrapper(inv), inv.field_7547.size() + inv.field_7548.size(),
                inv.field_7547.size() + inv.field_7548.size() + inv.field_7544.size());
    }
}
