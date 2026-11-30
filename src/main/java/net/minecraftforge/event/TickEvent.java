package net.minecraftforge.event;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import net.minecraft.class_1657;
import net.minecraft.class_1937;
import net.minecraft.class_3222;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.LogicalSide;

/**
 * 每 tick 一次的事件族（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.event.TickEvent}）。
 *
 * <p>上游形状（{@code javap -p} 抄自 {@code forge-1.20.1-47.4.28-universal.jar}）：
 * <ul>
 *   <li>{@code TickEvent} 自身持有 {@code type}、{@code side}、{@code phase} 三个 public final 字段，
 *       构造器 {@code (Type, LogicalSide, Phase)}；</li>
 *   <li>子类 {@code ServerTickEvent(Phase, BooleanSupplier, MinecraftServer)}、
 *       {@code ClientTickEvent(Phase)}、{@code PlayerTickEvent(Phase, Player)}、
 *       {@code LevelTickEvent(LogicalSide, Phase, Level, BooleanSupplier)}、
 *       {@code RenderTickEvent(Phase, float)}；</li>
 *   <li><b>{@code MinecraftServer} 在这个 jar 里保留官方名</b>（SRG→intermediary 是恒等映射），
 *       而 {@code class_1132} 是 {@code IntegratedServer}（{@code javap}：{@code extends
 *       net.minecraft.server.MinecraftServer}，构造器吃 {@code class_310}）。子类与父类在
 *       {@code getServer()} 的描述符上<b>不互换</b>：写成 {@code class_1132} 能编过，而模组在
 *       {@code ServerTickEvent#getServer()} 上拿到的链接会直接 {@code NoSuchMethodError}。</li>
 *   <li>{@code haveTime()} 在服务端/关卡那两个子类上存在，语义是「这个 tick 还剩不到 50ms」——
 *       上游就是问 {@code BooleanSupplier}，所以这里把那个 supplier 原样存着并直接问它，
 *       不自己另算一份时间。</li>
 * </ul>
 *
 * <p><b>本类不派发任何事件</b>：tick 的驱动方是游戏本身，我们只是让模组的监听器能链接上、能读到字段。
 * 没实现的上游成员不在此声明（调用会在链接期得到 {@code NoSuchMethodError}，而不是拿到编造的值）。
 */
public class TickEvent extends Event {

    /** 上游 {@code TickEvent.Type} 的五个常量，顺序照 {@code javap} 原文。 */
    public enum Type {
        LEVEL,
        PLAYER,
        CLIENT,
        SERVER,
        RENDER
    }

    /** 上游 {@code TickEvent.Phase}：一个 tick 的开头与结尾。 */
    public enum Phase {
        START,
        END
    }

    public final Type type;
    public final LogicalSide side;
    public final Phase phase;

    public TickEvent(Type type, LogicalSide side, Phase phase) {
        this.type = Objects.requireNonNull(type, "type");
        this.side = Objects.requireNonNull(side, "side");
        this.phase = Objects.requireNonNull(phase, "phase");
    }

    /** 服务端 tick。 */
    public static class ServerTickEvent extends TickEvent {

        private final BooleanSupplier haveTime;
        private final MinecraftServer server;

        public ServerTickEvent(Phase phase, BooleanSupplier haveTime, MinecraftServer server) {
            super(Type.SERVER, LogicalSide.SERVER, phase);
            this.haveTime = Objects.requireNonNull(haveTime, "haveTime");
            this.server = server;
        }

        public boolean haveTime() {
            return haveTime.getAsBoolean();
        }

        public MinecraftServer getServer() {
            return server;
        }
    }

    /** 客户端主循环 tick（没有 side 字段可读以外的信息，上游构造器只有一个 Phase）。 */
    public static class ClientTickEvent extends TickEvent {

        public ClientTickEvent(Phase phase) {
            super(Type.CLIENT, LogicalSide.CLIENT, phase);
        }
    }

    /** 玩家 tick：{@code player} 是 public final 字段，模组直接读它。 */
    public static class PlayerTickEvent extends TickEvent {

        public final class_1657 player;

        public PlayerTickEvent(Phase phase, class_1657 player) {
            // 上游：`player instanceof ServerPlayer ? LogicalSide.SERVER : LogicalSide.CLIENT`。
            // 写死 SERVER 能跑、不崩，但客户端玩家的 tick 事件会报成服务端——按 side 分支的模组走错路，
            // 而日志里一切正常。这是「能跑但结果错」，比链接失败更难查。
            super(Type.PLAYER, player instanceof class_3222 ? LogicalSide.SERVER : LogicalSide.CLIENT, phase);
            this.player = Objects.requireNonNull(player, "player");
        }
    }

    /** 渲染帧 tick：{@code renderTickTime} 是 public final 字段，上游 19 处引用。 */
    public static class RenderTickEvent extends TickEvent {

        public final float renderTickTime;

        public RenderTickEvent(Phase phase, float renderTickTime) {
            super(Type.RENDER, LogicalSide.CLIENT, phase);
            this.renderTickTime = renderTickTime;
        }
    }

    /** 单个关卡（维度）的 tick：{@code level} 是 public final 字段。 */
    public static class LevelTickEvent extends TickEvent {

        public final class_1937 level;
        private final BooleanSupplier haveTime;

        public LevelTickEvent(LogicalSide side, Phase phase, class_1937 level, BooleanSupplier haveTime) {
            super(Type.LEVEL, side, phase);
            this.level = Objects.requireNonNull(level, "level");
            this.haveTime = Objects.requireNonNull(haveTime, "haveTime");
        }

        public boolean haveTime() {
            return haveTime.getAsBoolean();
        }
    }
}
