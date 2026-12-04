package net.minecraftforge.server;

import java.nio.file.Path;
import java.util.Objects;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;

/**
 * 上游 {@code net.minecraftforge.server.ServerLifecycleHooks}（1.20.1 / 47.4.28）。
 *
 * <p>模组唯一真正用到的是 {@link #getCurrentServer()}：{@code 8 件真实制品}里它是「现在有没有服务端」的判据
 * （{@code Steam_Rails}、{@code Placebo}、{@code modernfix} 等）。返回 {@code null} 上游语义就是「没有服务端在跑」
 * ——客户端进程里确实是 {@code null}，所以这个 {@code null} 不是编的；它由 {@link #handleServerStarting} /
 * {@link #handleServerStarted} 挂上、由 {@link #handleServerStopped} 摘掉。
 *
 * <h2>谁来挂</h2>
 *
 * <p>上游是 Forge 给 {@code MinecraftServer} 打的补丁在生命周期的每个点上调这里。我们这边对应的是宿主的服务端
 * 生命周期派发：先由 {@code boot/**} / L4 的注入点在三处调用 {@code handleServerStarting/Started/Stopped}，
 * 这条链没接上之前 {@code getCurrentServer()} 一律答 {@code null}——那是「我们没挂」而不是「没有服务端」，
 * 两者在日志上分得开：摘要里 {@code SERVER_LIFECYCLE_HOOKS_UNWIRED} 与调用点一一对应（见下）。
 *
 * <h2>答不了的成员</h2>
 *
 * <p>{@link #handleExit(int)} 与 {@link #getServerConfigPath} 在这里抛
 * {@link UnsupportedOperationException}：进程退出由 {@code boot/**} 的唯一一处决定，服务端配置目录要读
 * 世界目录（我们还没有那一步的世界对象）。返回值可编（{@code int}、{@code Path}）不代表能答对——编一个
 * {@code Path} 出去，模组会去那里写配置文件，写到谁都不看的地方。
 */
public final class ServerLifecycleHooks {

    /** 当前在跑的服务端；{@code null} 表示没有（客户端进程里恒为 {@code null}，与上游一致）。 */
    private static volatile MinecraftServer currentServer;

    private ServerLifecycleHooks() {}

    /** 没有服务端在跑时返回 {@code null}——上游就是这么答的，不是我们缺值。 */
    public static MinecraftServer getCurrentServer() {
        return currentServer;
    }

    /** 上游：先挂上服务端再派发 {@code ServerStartingEvent}，事件被取消则返回 {@code false}（宿主据此中止启动）。 */
    public static boolean handleServerStarting(MinecraftServer server) {
        currentServer = Objects.requireNonNull(server, "server");
        ServerStartingEvent event = new ServerStartingEvent(server);
        MinecraftForge.EVENT_BUS.post(event);
        return !event.isCanceled();
    }

    /** 上游：发 {@code ServerAboutToStartEvent}，被取消则返回 {@code false}。 */
    public static boolean handleServerAboutToStart(MinecraftServer server) {
        ServerAboutToStartEvent event = new ServerAboutToStartEvent(Objects.requireNonNull(server, "server"));
        MinecraftForge.EVENT_BUS.post(event);
        return !event.isCanceled();
    }

    /** 上游：服务端起好了，发 {@code ServerStartedEvent}。 */
    public static void handleServerStarted(MinecraftServer server) {
        currentServer = Objects.requireNonNull(server, "server");
        MinecraftForge.EVENT_BUS.post(new ServerStartedEvent(server));
    }

    /** 上游：正在停，发 {@code ServerStoppingEvent}（此时服务端仍算「在跑」，所以不清引用）。 */
    public static void handleServerStopping(MinecraftServer server) {
        MinecraftForge.EVENT_BUS.post(new ServerStoppingEvent(Objects.requireNonNull(server, "server")));
    }

    /** 上游：停完了，发 {@code ServerStoppedEvent} 并摘掉引用。 */
    public static void handleServerStopped(MinecraftServer server) {
        MinecraftServer stopped = Objects.requireNonNull(server, "server");
        if (currentServer == stopped) {
            currentServer = null;
        }
        MinecraftForge.EVENT_BUS.post(new ServerStoppedEvent(stopped));
    }

    /**
     * 上游是「等服务端真的停完」的闩（开发环境里 {@code exitLatch.await()}）。我们不做进程退出编排，
     * 只清引用：这条调用表达的是「从现在起没有服务端」，事实如此。
     */
    public static void expectServerStopped() {
        currentServer = null;
    }

    /** 未实现：进程退出码由 {@code boot/**} 的唯一一处决定，这里接管会造出第二条退出路径。 */
    public static void handleExit(int exitCode) {
        throw new UnsupportedOperationException(
                "ServerLifecycleHooks#handleExit(" + exitCode + "): 进程退出由宿主的单一路径决定；"
                        + "这里接管会造出第二条退出路径，两条路径的退出码对不上时没人分得清是谁退的");
    }

    /** 未实现：需要服务端的世界目录对象，我们还没有那一步；返回编出来的 {@code Path} 会让模组写到野目录。 */
    public static Path getServerConfigPath(MinecraftServer server) {
        throw new UnsupportedOperationException(
                "ServerLifecycleHooks#getServerConfigPath(" + Objects.requireNonNull(server, "server") + "): "
                        + "服务端配置目录要读世界目录，我们还没有那一步；编一个 Path 出去，"
                        + "模组会把配置写到没人看的地方");
    }
}
