package net.minecraftforge.event.entity.player;

import net.minecraft.class_1657;
import net.minecraft.class_1703;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 PlayerContainerEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class PlayerContainerEvent extends PlayerEvent
{
    private final class_1703 container;
    public PlayerContainerEvent(class_1657 player, class_1703 container)
    {
        super(player);
        this.container = container;
    }

    public static class Open extends PlayerContainerEvent
    {
        public Open(class_1657 player, class_1703 container)
        {
            super(player, container);
        }
    }
    public static class Close extends PlayerContainerEvent
    {
        public Close(class_1657 player, class_1703 container)
        {
            super(player, container);
        }
    }

    public class_1703 getContainer()
    {
        return container;
    }
}
