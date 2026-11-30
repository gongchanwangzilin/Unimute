package net.minecraftforge.event.server;

import net.minecraft.server.MinecraftServer;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 ServerAboutToStartEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class ServerAboutToStartEvent extends ServerLifecycleEvent {

    public ServerAboutToStartEvent(MinecraftServer server)
    {
        super(server);
    }
}
