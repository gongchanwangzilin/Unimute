package net.minecraftforge.client.event;

import net.minecraft.class_2535;
import net.minecraft.class_636;
import net.minecraft.class_746;
import net.minecraftforge.eventbus.api.Event;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.ClientPlayerNetworkEvent}
 *
 * <p>机械移植自 {@code forge-1.20.1-47.4.28-sources.jar}：成员名、描述符、嵌套类层级、构造器可见性
 * 与上游逐字段一致；MC 类型写运行期 intermediary 名（模组字节码描述符里的就是这些名字）。
 *
 * <p><b>已实现</b>（全部九个成员，与上游同名同封装）：
 * {@code ClientPlayerNetworkEvent(MultiPlayerGameMode, LocalPlayer, Connection)}（{@code protected}）、
 * {@code getMultiPlayerGameMode()}、{@code getPlayer()}、{@code getConnection()}；
 * {@code LoggingIn(MultiPlayerGameMode, LocalPlayer, Connection)}、
 * {@code LoggingOut(MultiPlayerGameMode, LocalPlayer, Connection)}（含三个 {@code @Override} 访问器）、
 * {@code Clone(MultiPlayerGameMode, LocalPlayer, LocalPlayer, Connection)} + {@code getOldPlayer()} /
 * {@code getNewPlayer()} / {@code getPlayer()}。
 * <b>未实现</b>：无。
 *
 * <p><b>这里刻意没有任何 {@code Objects.requireNonNull}</b>：上游 {@code LoggingOut} 的三个参数
 * 在「新建单人存档 / 刚连上多人服务器」这两种情形下就是 {@code null}（上游 javadoc 原文
 * 「may be {@code null} in certain situations such as the creating a new integrated server」，
 * 且 {@code LoggingOut} 把 {@code getMultiPlayerGameMode()} 改写成可空返回）。基类里加一道非空守卫，
 * 等于把上游明确合法的登出事件变成我们抛的 NPE——玩家看到的是加载器崩了，模组作者会说这不该他管。
 */
public abstract class ClientPlayerNetworkEvent extends Event {

    private final class_636 multiPlayerGameMode;

    private final class_746 player;

    private final class_2535 connection;

    protected ClientPlayerNetworkEvent(class_636 multiPlayerGameMode, class_746 player, class_2535 connection) {
        this.multiPlayerGameMode = multiPlayerGameMode;
        this.player = player;
        this.connection = connection;
    }

    public class_636 getMultiPlayerGameMode() {
        return multiPlayerGameMode;
    }

    public class_746 getPlayer() {
        return player;
    }

    public class_2535 getConnection() {
        return connection;
    }

    /** 客户端玩家登入服务器之后触发（玩家已初始化）。不可取消、无返回值。 */
    public static class LoggingIn extends ClientPlayerNetworkEvent {

        public LoggingIn(class_636 controller, class_746 player, class_2535 networkManager) {
            super(controller, player, networkManager);
        }
    }

    /**
     * 客户端玩家登出时触发；创建新的内置服务器（单人存档）时也会触发，
     * 因此三个参数**可以为 null**——上游把这条写进 javadoc，并把三个访问器都覆写成可空返回。
     */
    public static class LoggingOut extends ClientPlayerNetworkEvent {

        public LoggingOut(class_636 controller, class_746 player, class_2535 networkManager) {
            super(controller, player, networkManager);
        }

        @Override
        public class_636 getMultiPlayerGameMode() {
            return super.getMultiPlayerGameMode();
        }

        @Override
        public class_746 getPlayer() {
            return super.getPlayer();
        }

        @Override
        public class_2535 getConnection() {
            return super.getConnection();
        }
    }

    /** 客户端玩家重生（换了新的玩家实例）时触发。 */
    public static class Clone extends ClientPlayerNetworkEvent {

        private final class_746 oldPlayer;

        public Clone(class_636 pc, class_746 oldPlayer, class_746 newPlayer, class_2535 networkManager) {
            super(pc, newPlayer, networkManager);
            this.oldPlayer = oldPlayer;
        }

        public class_746 getOldPlayer() {
            return oldPlayer;
        }

        public class_746 getNewPlayer() {
            return super.getPlayer();
        }

        @Override
        public class_746 getPlayer() {
            return super.getPlayer();
        }
    }
}
