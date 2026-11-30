package net.minecraftforge.event.entity.living;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1429;
import net.minecraft.class_1657;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 AnimalTameEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
public class AnimalTameEvent extends LivingEvent
{
    private final class_1429 animal;
    private final class_1657 tamer;

    public AnimalTameEvent(class_1429 animal, class_1657 tamer)
    {
        super(animal);
        this.animal = animal;
        this.tamer = tamer;
    }

    public class_1429 getAnimal()
    {
        return animal;
    }

    public class_1657 getTamer()
    {
        return tamer;
    }
}
