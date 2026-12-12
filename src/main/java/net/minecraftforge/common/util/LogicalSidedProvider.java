package net.minecraftforge.common.util;

import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.class_1255;
import net.minecraft.class_1937;
import net.minecraft.class_310;
import net.minecraft.class_3738;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.LogicalSide;

/**
 * 按逻辑侧取宿主对象（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.util.LogicalSidedProvider}，成员面取自
 * {@code forge-1.20.1-47.4.28-universal.jar} 的 {@code javap -p -s}：两个公开常量、{@code setClient}/{@code setServer}、
 * 一个 {@code get(LogicalSide)}，构造器 {@code private}）。
 *
 * <p><b>它解决什么</b>：模组代码在「客户端 / 服务端」两种形态下拿同一个对象的入口。加载器在启动时用
 * {@code setClient}/{@code setServer} 塞进两个取对象的函数，之后模组用 {@code get(LogicalSide)} 取。
 *
 * <p><b>命名空间</b>：intermediary。{@code BlockableEventLoop} = {@code class_1255}、{@code TickTask} = {@code class_3738}、
 * {@code Minecraft} = {@code class_310}、{@code Level} = {@code class_1937}、
 * {@code MinecraftServer} 在 intermediary 里就是这个名字（未参与混淆的包）；{@code Minecraft#level}（上游 {@code f_91073_}）的中间名是 {@code field_1687}，
 * 经 {@code libs/maps/srg-intermediary-*.tiny} 反查。
 *
 * <p><b>两个常量照上游字节码的差别</b>：
 * {@code WORKQUEUE} 两侧都直接返回 {@code supplier.get()}（客户端给 {@code Minecraft}、服务端给 {@code MinecraftServer}，
 * 两者都是 {@code BlockableEventLoop} 的子类）；{@code CLIENTWORLD} 的客户端侧是 {@code Optional.of(level)}、
 * 服务端侧<b>恒为 {@code Optional.empty()}</b>。
 *
 * <p><b>两个「上游也没兜」的地方，照抄不修饰</b>：
 * ① {@code setClient}/{@code setServer} 之前调 {@code get} 会 {@code NullPointerException}（静态字段是 null）；
 * ② {@code CLIENTWORLD} 客户端侧用的是 {@code Optional.of}——客户端还没进世界（{@code level == null}）时它会抛，
 * 不是给空。加载器自己用的时候要在这之前问，而不是指望它兜住。
 */
public class LogicalSidedProvider<T> {

    /** 该侧的主线程事件循环（客户端 {@code Minecraft}、服务端 {@code MinecraftServer}）。 */
    public static final LogicalSidedProvider<class_1255<? super class_3738>> WORKQUEUE =
            new LogicalSidedProvider<>(Supplier::get, Supplier::get);

    /** 客户端侧当前世界；服务端侧恒为空——上游就是这个名字与这个语义，别按名字猜它在服务端也成立。 */
    public static final LogicalSidedProvider<Optional<class_1937>> CLIENTWORLD =
            new LogicalSidedProvider<>(client -> Optional.of(client.get().field_1687), server -> Optional.empty());

    private static Supplier<class_310> client;
    private static Supplier<MinecraftServer> server;

    private final Function<Supplier<class_310>, T> clientSide;
    private final Function<Supplier<MinecraftServer>, T> serverSide;

    public static void setClient(Supplier<class_310> client) {
        LogicalSidedProvider.client = client;
    }

    public static void setServer(Supplier<MinecraftServer> server) {
        LogicalSidedProvider.server = server;
    }

    private LogicalSidedProvider(Function<Supplier<class_310>, T> clientSide,
            Function<Supplier<MinecraftServer>, T> serverSide) {
        this.clientSide = clientSide;
        this.serverSide = serverSide;
    }

    /** 按逻辑侧取值；{@code LogicalSide.CLIENT} 走客户端函数，其余走服务端函数（上游用的是 {@code ==}，不是 {@code equals}）。 */
    public T get(LogicalSide side) {
        return side == LogicalSide.CLIENT ? clientSide.apply(client) : serverSide.apply(server);
    }
}
