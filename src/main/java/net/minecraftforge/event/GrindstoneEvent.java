package net.minecraftforge.event;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;
import net.minecraft.class_1799;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 GrindstoneEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public abstract class GrindstoneEvent extends Event
{
    private final class_1799 top;
    private final class_1799 bottom;
    private int xp;

    protected GrindstoneEvent(class_1799 top, class_1799 bottom, int xp)
    {
        this.top = top;
        this.bottom = bottom;
        this.xp = xp;
    }

    public class_1799 getTopItem()
    {
        return top;
    }

    public class_1799 getBottomItem()
    {
        return bottom;
    }

    public int getXp()
    {
        return xp;
    }

    public void setXp(int xp)
    {
        this.xp = xp;
    }

    @Cancelable
    public static class OnPlaceItem extends GrindstoneEvent
    {
        private class_1799 output;

        public OnPlaceItem(class_1799 top, class_1799 bottom, int xp)
        {
            super(top, bottom, xp);
            this.output = class_1799.field_8037;
        }

        public class_1799 getOutput()
        {
            return output;
        }

        public void setOutput(class_1799 output)
        {
            this.output = output;
        }
    }

    @Cancelable
    public static class OnTakeItem extends GrindstoneEvent
    {
        private class_1799 newTop = class_1799.field_8037;
        private class_1799 newBottom = class_1799.field_8037;

        public OnTakeItem(class_1799 top, class_1799 bottom, int xp)
        {
            super(top, bottom, xp);
        }

        public class_1799 getNewTopItem()
        {
            return newTop;
        }

        public class_1799 getNewBottomItem()
        {
            return newBottom;
        }

        public void setNewTopItem(class_1799 newTop)
        {
            this.newTop = newTop;
        }

        public void setNewBottomItem(class_1799 newBottom)
        {
            this.newBottom = newBottom;
        }

        public int getXp()
        {
            return super.getXp();
        }
    }
}
