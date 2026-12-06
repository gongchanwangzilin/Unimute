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
 * 按「逻辑侧」取同一个对象的两份实现（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.util.LogicalSidedProvider}）。
 *
 * <p>上游形状（{@code javap -p -s} 原文）：私有构造器 + 两个 {@code Function} 字段，
 * 静态字段 {@code WORKQUEUE}（{@code LogicalSidedProvider<BlockableEventLoop<? super TickTask>>}）与
 * {@code CLIENTWORLD}（{@code LogicalSidedProvider<Optional<Level>>}），
 * 静态 {@code setClient}/{@code setServer} 两个写入点，实例方法 {@code get(LogicalSide)}。
 *
 * <p><b>两个 lambda 的形态是照 {@code javap -v} 的 {@code BootstrapMethods} 还原的</b>，不是猜的：
 * <ul>
 *   <li>{@code WORKQUEUE} 的两侧都是「取 {@code Supplier} 的值再 {@code checkcast BlockableEventLoop}」
 *       （{@code BootstrapMethods} 第 0 项：{@code Supplier.get} + 返回类型 {@code BlockableEventLoop}）。
 *       源码里这一跳只能写成「先擦成 {@code Object} 再转」——两个无关类之间直接强转 javac 不许；
 *       代价是**客户端侧调用会 {@code ClassCastException}**（{@code Minecraft} 不是 {@code BlockableEventLoop}），
 *       上游同样如此，工作队列只该在服务端侧取。</li>
 *   <li>{@code CLIENTWORLD} 的服务端侧是「忽略入参，返回 {@code Optional.empty()}」
 *       （{@code lambda$static$1} 的字节码只有一句 {@code Optional.empty()}）；客户端侧是
 *       {@code Optional.of(client.level)}（{@code f_91073_} = {@code Minecraft#level}，中介名 {@code field_1687}）。</li>
 * </ul>
 *
 * <p>{@code get(side)} 的判据是 {@code side == LogicalSide.CLIENT ? clientSide : serverSide}
 * ——上游比的是枚举常量本身，不是 {@code isServer()}。
 */
public class LogicalSidedProvider<T> {

    /** 服务端/客户端的工作队列（{@code BlockableEventLoop}；只该在服务端侧取值）。 */
    @SuppressWarnings("unchecked")
    public static final LogicalSidedProvider<class_1255<? super class_3738>> WORKQUEUE =
            new LogicalSidedProvider<>(
                    supplier -> (class_1255<? super class_3738>) (Object) supplier.get(),
                    supplier -> (class_1255<? super class_3738>) (Object) supplier.get());

    /** 当前世界：客户端给 {@code Optional.of(level)}，服务端恒空。 */
    public static final LogicalSidedProvider<Optional<class_1937>> CLIENTWORLD =
            new LogicalSidedProvider<>(
                    supplier -> Optional.of(supplier.get().field_1687),
                    supplier -> Optional.empty());

    private static Supplier<class_310> client;

    private static Supplier<MinecraftServer> server;

    private final Function<Supplier<class_310>, T> clientSide;

    private final Function<Supplier<MinecraftServer>, T> serverSide;

    private LogicalSidedProvider(Function<Supplier<class_310>, T> clientSide,
            Function<Supplier<MinecraftServer>, T> serverSide) {
        this.clientSide = clientSide;
        this.serverSide = serverSide;
    }

    /** 宿主在客户端起来时注入取值器。 */
    public static void setClient(Supplier<class_310> client) {
        LogicalSidedProvider.client = client;
    }

    /** 宿主在服务端起来时注入取值器。 */
    public static void setServer(Supplier<MinecraftServer> server) {
        LogicalSidedProvider.server = server;
    }

    /** 按逻辑侧取值（判据是与 {@code LogicalSide.CLIENT} 的同一性比较，与上游一致）。 */
    public T get(LogicalSide side) {
        if (side == LogicalSide.CLIENT) {
            return clientSide.apply(client);
        }
        return serverSide.apply(server);
    }
}
