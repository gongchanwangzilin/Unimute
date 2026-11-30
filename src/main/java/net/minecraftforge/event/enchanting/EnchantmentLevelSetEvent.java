package net.minecraftforge.event.enchanting;

import net.minecraft.class_1799;
import net.minecraft.class_1937;
import net.minecraft.class_2338;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 EnchantmentLevelSetEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class EnchantmentLevelSetEvent extends net.minecraftforge.eventbus.api.Event
{
    private final class_1937 level;
    private final class_2338 pos;
    private final int enchantRow;
    private final int power;
    private final class_1799 itemStack;
    private final int originalLevel;
    private int enchantLevel;

    public EnchantmentLevelSetEvent(class_1937 level, class_2338 pos, int enchantRow, int power, class_1799 itemStack, int enchantLevel)
    {
        this.level = level;
        this.pos = pos;
        this.enchantRow = enchantRow;
        this.power = power;
        this.itemStack = itemStack;
        this.originalLevel = enchantLevel;
        this.enchantLevel = enchantLevel;
    }

    public class_1937 getLevel()
    {
        return level;
    }

    public class_2338 getPos()
    {
        return pos;
    }

    public int getEnchantRow()
    {
        return enchantRow;
    }

    public int getPower()
    {
        return power;
    }

    public class_1799 getItem()
    {
        return itemStack;
    }

    public int getOriginalLevel()
    {
        return originalLevel;
    }

    public int getEnchantLevel()
    {
        return enchantLevel;
    }

    public void setEnchantLevel(int level)
    {
        this.enchantLevel = level;
    }
}
