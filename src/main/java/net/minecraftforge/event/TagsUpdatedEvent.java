package net.minecraftforge.event;

import net.minecraftforge.eventbus.api.Event;
import net.minecraft.class_5455;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 TagsUpdatedEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class TagsUpdatedEvent extends Event
{
    private final class_5455 registryAccess;
    private final UpdateCause updateCause;
    private final boolean integratedServer;

    public TagsUpdatedEvent(class_5455 registryAccess, boolean fromClientPacket, boolean isIntegratedServerConnection)
    {
        this.registryAccess = registryAccess;
        this.updateCause = fromClientPacket ? UpdateCause.CLIENT_PACKET_RECEIVED : UpdateCause.SERVER_DATA_LOAD;
        this.integratedServer = isIntegratedServerConnection;
    }

    public class_5455 getRegistryAccess()
    {
        return registryAccess;
    }

    public UpdateCause getUpdateCause()
    {
        return updateCause;
    }

    public boolean shouldUpdateStaticData()
    {
        return updateCause == UpdateCause.SERVER_DATA_LOAD || !integratedServer;
    }

    public enum UpdateCause
    {

        SERVER_DATA_LOAD,

        CLIENT_PACKET_RECEIVED
    }
}
