package net.minecraftforge.event;

import java.util.List;
import net.minecraftforge.eventbus.api.Event;
import net.minecraft.class_3222;
import net.minecraft.class_3324;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 OnDatapackSyncEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class OnDatapackSyncEvent extends Event {
    private final class_3324 playerList;

    private final class_3222 player;

    public OnDatapackSyncEvent(class_3324 playerList, class_3222 player) {
        this.playerList = playerList;
        this.player = player;
    }

    public class_3324 getPlayerList() {
        return this.playerList;
    }

    public class_3222 getPlayer() {
        return this.player;
    }

    public List<class_3222> getPlayers() {
        return this.player == null ? this.playerList.method_14571() : List.of(this.player);
    }
}
