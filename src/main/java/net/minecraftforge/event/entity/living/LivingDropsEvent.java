package net.minecraftforge.event.entity.living;

import java.util.Collection;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1282;
import net.minecraft.class_1309;
import net.minecraft.class_1542;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 LivingDropsEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@net.minecraftforge.eventbus.api.Cancelable
public class LivingDropsEvent extends LivingEvent
{
    private final class_1282 source;
    private final Collection<class_1542> drops;
    private final int lootingLevel;
    private final boolean recentlyHit;

    public LivingDropsEvent(class_1309 entity, class_1282 source, Collection<class_1542> drops, int lootingLevel, boolean recentlyHit)
    {
        super(entity);
        this.source = source;
        this.drops = drops;
        this.lootingLevel = lootingLevel;
        this.recentlyHit = recentlyHit;
    }

    public class_1282 getSource()
    {
        return source;
    }

    public Collection<class_1542> getDrops()
    {
        return drops;
    }

    public int getLootingLevel()
    {
        return lootingLevel;
    }

    public boolean isRecentlyHit()
    {
        return recentlyHit;
    }
}
