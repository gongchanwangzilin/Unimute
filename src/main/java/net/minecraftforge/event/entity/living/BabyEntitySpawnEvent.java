package net.minecraftforge.event.entity.living;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1296;
import net.minecraft.class_1308;
import net.minecraft.class_1429;
import net.minecraft.class_1657;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 BabyEntitySpawnEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
public class BabyEntitySpawnEvent extends net.minecraftforge.eventbus.api.Event
{
    private final class_1308 parentA;
    private final class_1308 parentB;
    private final class_1657 causedByPlayer;
    private class_1296 child;

    public BabyEntitySpawnEvent(class_1308 parentA, class_1308 parentB, class_1296 proposedChild)
    {

        class_1657 causedByPlayer = null;
        if (parentA instanceof class_1429) {
            causedByPlayer = ((class_1429)parentA).method_6478();
        }

        if (causedByPlayer == null && parentB instanceof class_1429)
        {
            causedByPlayer = ((class_1429)parentB).method_6478();
        }

        this.parentA = parentA;
        this.parentB = parentB;
        this.causedByPlayer = causedByPlayer;
        this.child = proposedChild;
    }

    public class_1308 getParentA()
    {
        return parentA;
    }

    public class_1308 getParentB()
    {
        return parentB;
    }

    public class_1657 getCausedByPlayer()
    {
        return causedByPlayer;
    }

    public class_1296 getChild()
    {
        return child;
    }

    public void setChild(class_1296 proposedChild)
    {
        child = proposedChild;
    }
}
