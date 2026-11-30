package net.minecraftforge.event.entity.player;

import com.google.common.base.Preconditions;
import java.util.List;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1536;
import net.minecraft.class_1799;
import net.minecraft.class_2371;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 ItemFishedEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
public class ItemFishedEvent extends PlayerEvent
{
    private final class_2371<class_1799> stacks = class_2371.method_10211();
    private final class_1536 hook;
    private int rodDamage;

    public ItemFishedEvent(List<class_1799> stacks, int rodDamage, class_1536 hook)
    {
        super(hook.method_6947());
        this.stacks.addAll(stacks);
        this.rodDamage = rodDamage;
        this.hook = hook;
    }

    public int getRodDamage()
    {
        return rodDamage;
    }

    public void damageRodBy(int rodDamage)
    {
        Preconditions.checkArgument(rodDamage >= 0);
        this.rodDamage = rodDamage;
    }

    public class_2371<class_1799> getDrops()
    {
        return stacks;
    }

    public class_1536 getHookEntity()
    {
        return hook;
    }
}
