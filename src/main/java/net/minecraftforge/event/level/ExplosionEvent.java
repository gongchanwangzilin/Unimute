package net.minecraftforge.event.level;

import java.util.List;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;
import net.minecraft.class_1297;
import net.minecraft.class_1927;
import net.minecraft.class_1937;
import net.minecraft.class_2338;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 ExplosionEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class ExplosionEvent extends Event
{
    private final class_1937 level;
    private final class_1927 explosion;

    public ExplosionEvent(class_1937 level, class_1927 explosion)
    {
        this.level = level;
        this.explosion = explosion;
    }

    public class_1937 getLevel()
    {
        return level;
    }

    public class_1927 getExplosion()
    {
        return explosion;
    }

    @Cancelable
    public static class Start extends ExplosionEvent
    {
        public Start(class_1937 level, class_1927 explosion)
        {
            super(level, explosion);
        }
    }

    public static class Detonate extends ExplosionEvent
    {
        private final List<class_1297> entityList;

        public Detonate(class_1937 level, class_1927 explosion, List<class_1297> entityList)
        {
            super(level, explosion);
            this.entityList = entityList;
        }

        public List<class_2338> getAffectedBlocks()
        {
            return getExplosion().method_8346();
        }

        public List<class_1297> getAffectedEntities()
        {
            return entityList;
        }
    }
}
