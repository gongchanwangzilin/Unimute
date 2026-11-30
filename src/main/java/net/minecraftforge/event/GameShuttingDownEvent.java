package net.minecraftforge.event;

import net.minecraftforge.eventbus.api.Event;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 GameShuttingDownEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class GameShuttingDownEvent extends Event
{
    public GameShuttingDownEvent() {}
}
