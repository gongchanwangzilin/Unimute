package net.minecraftforge.event.entity;

import java.util.Objects;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1676;
import net.minecraft.class_239;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 ProjectileImpactEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
public class ProjectileImpactEvent extends EntityEvent
{
    private final class_239 ray;
    private final class_1676 projectile;

    private ImpactResult result = ImpactResult.DEFAULT;

    public ProjectileImpactEvent(class_1676 projectile, class_239 ray)
    {
        super(projectile);
        this.ray = ray;
        this.projectile = projectile;
    }

    @Deprecated(forRemoval = true, since = "1.20.1")
    public void setCanceled(boolean cancel)
    {
        super.setCanceled(cancel);
    }

    public class_239 getRayTraceResult()
    {
        return ray;
    }

    public class_1676 getProjectile()
    {
        return projectile;
    }

    public void setImpactResult(ImpactResult newResult)
    {
        this.result = Objects.requireNonNull(newResult, "ImpactResult cannot be null");
    }

    public ImpactResult getImpactResult()
    {
        return result;
    }

    public enum ImpactResult
    {

        DEFAULT,

        SKIP_ENTITY,

        STOP_AT_CURRENT,

        STOP_AT_CURRENT_NO_DAMAGE
    }
}
