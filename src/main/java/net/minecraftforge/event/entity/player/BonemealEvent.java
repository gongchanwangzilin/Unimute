package net.minecraftforge.event.entity.player;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1657;
import net.minecraft.class_1799;
import net.minecraft.class_1937;
import net.minecraft.class_2338;
import net.minecraft.class_2680;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 BonemealEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
@net.minecraftforge.eventbus.api.Event.HasResult
public class BonemealEvent extends PlayerEvent
{

    private final class_1937 level;
    private final class_2338 pos;
    private final class_2680 block;
    private final class_1799 stack;

    public BonemealEvent(class_1657 player, class_1937 level, class_2338 pos, class_2680 block, class_1799 stack)
    {
        super(player);
        this.level = level;
        this.pos = pos;
        this.block = block;
        this.stack = stack;
    }

    public class_1937 getLevel()
    {
        return level;
    }

    public class_2338 getPos()
    {
        return pos;
    }

    public class_2680 getBlock()
    {
        return block;
    }

    public class_1799 getStack()
    {
        return stack;
    }
}
