package net.minecraftforge.event.entity.living;

import net.minecraft.class_1304;
import net.minecraft.class_1309;
import net.minecraft.class_1799;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 LivingEquipmentChangeEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class LivingEquipmentChangeEvent extends LivingEvent
{
    private final class_1304 slot;
    private final class_1799 from;
    private final class_1799 to;

    public LivingEquipmentChangeEvent(class_1309 entity, class_1304 slot, class_1799 from, class_1799 to)
    {
        super(entity);
        this.slot = slot;
        this.from = from;
        this.to = to;
    }

    public class_1304 getSlot() { return this.slot; }
    public class_1799 getFrom() { return this.from; }
    public class_1799 getTo() { return this.to; }
}
