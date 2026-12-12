package net.fabricmc.fabric.api.networking.v1;

import java.util.Collection;
import java.util.Collections;
import java.util.Objects;
import net.minecraft.class_1297;
import net.minecraft.class_1923;
import net.minecraft.class_2338;
import net.minecraft.class_2382;
import net.minecraft.class_243;
import net.minecraft.class_2586;
import net.minecraft.class_3218;
import net.minecraft.class_3222;
import net.minecraft.server.MinecraftServer;

/**
 * 上游 {@code fabric-networking-api-v1 1.3.11+1802ada577}（Minecraft 1.20.1）的 {@code PlayerLookup}。
 *
 * <p><b>依据</b>：{@code fabric-networking-api-v1-1.3.11+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}。上游 {@code final class}、私有构造器、八个静态查询。
 *
 * <h2>对齐情况：三条实现，四条拒绝</h2>
 *
 * <ul>
 *   <li>{@link #all(MinecraftServer)}——<b>已实现</b>，字节码原样：{@code requireNonNull(server, "The server cannot be null")}，
 *       {@code server.method_3760()}（玩家管理器）非 null 时返回 {@code unmodifiableCollection(玩家列表)}，
 *       为 null 时返回空表。</li>
 *   <li>{@link #world(class_3218)}——<b>已实现</b>：{@code requireNonNull(world, "The world cannot be null")} +
 *       {@code unmodifiableCollection(world.method_18456())}。</li>
 *   <li>{@link #around(class_3218, class_243, double)} 与 {@link #around(class_3218, class_2382, double)}——
 *       <b>已实现</b>：半径先平方，再在 {@link #world} 的结果上按
 *       {@code player.method_5707(vec) <= r²} / {@code player.method_5649(x,y,z) <= r²} 过滤（上游两个 lambda 的字节码原样）。</li>
 *   <li>四条 {@code tracking(...)}——<b>按缺口码拒绝</b>。上游读的是打进原版的 mixin 访问器
 *       {@code ThreadedAnvilChunkStorageAccessor#getEntityTrackers()} 与 {@code EntityTrackerAccessor}：
 *       实体追踪表不在这两条以外的任何公开面上，我们改不了原版字节码，也没有等价的可读入口。
 *       返回空表会被模组读成「附近没人」，于是包发不出去而日志里什么都没有——所以抛，不返回空。</li>
 * </ul>
 */
public final class PlayerLookup {

    private PlayerLookup() {
    }

    /** 全服在线玩家（上游字节码原样：没有玩家管理器时返回空表）。 */
    public static Collection<class_3222> all(MinecraftServer server) {
        Objects.requireNonNull(server, "The server cannot be null");
        return server.method_3760() != null
                ? Collections.unmodifiableCollection(server.method_3760().method_14571())
                : Collections.emptyList();
    }

    /** 这个世界的全部玩家（上游字节码原样）。 */
    public static Collection<class_3222> world(class_3218 world) {
        Objects.requireNonNull(world, "The world cannot be null");
        return Collections.unmodifiableCollection(world.method_18456());
    }

    /** 正在追踪这个区块的玩家。<b>未实现</b>：缺实体追踪表（上游走 mixin 访问器）。 */
    public static Collection<class_3222> tracking(class_3218 world, class_1923 chunkPos) {
        throw unimplemented("tracking(ServerWorld, ChunkPos)");
    }

    /** 正在追踪这个实体的玩家。<b>未实现</b>：同上。 */
    public static Collection<class_3222> tracking(class_1297 entity) {
        throw unimplemented("tracking(Entity)");
    }

    /** 正在追踪这个方块实体的玩家。<b>未实现</b>：同上。 */
    public static Collection<class_3222> tracking(class_2586 blockEntity) {
        throw unimplemented("tracking(BlockEntity)");
    }

    /** 正在追踪这个坐标所在区块的玩家。<b>未实现</b>：同上。 */
    public static Collection<class_3222> tracking(class_3218 world, class_2338 pos) {
        throw unimplemented("tracking(ServerWorld, BlockPos)");
    }

    /** 半径内的玩家（上游字节码原样：半径平方后按距离比较）。 */
    public static Collection<class_3222> around(class_3218 world, class_243 pos, double radius) {
        double radiusSquared = radius * radius;
        return world(world).stream()
                .filter(player -> player.method_5707(pos) <= radiusSquared)
                .collect(java.util.stream.Collectors.toList());
    }

    /** 半径内的玩家（方块坐标版，上游字节码原样）。 */
    public static Collection<class_3222> around(class_3218 world, class_2382 pos, double radius) {
        double radiusSquared = radius * radius;
        return world(world).stream()
                .filter(player -> player.method_5649(pos.method_10263(), pos.method_10264(), pos.method_10260())
                        <= radiusSquared)
                .collect(java.util.stream.Collectors.toList());
    }

    /** 唯一的拒绝出口：点名缺哪块能力，并写一行缺口台账。 */
    private static UnsupportedOperationException unimplemented(String member) {
        String subject = "PlayerLookup#" + member;
        String capability = "实体追踪表（上游经 mixin 访问器读 ThreadedAnvilChunkStorage 的追踪表）";
        dev.unimute.host.RegistryBridge.shimMemberUnimplemented("fabric", subject, capability);
        return new UnsupportedOperationException(
                dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED
                        + " " + subject + " 需要" + capability + "，宿主还没有这一块，因此不实现。"
                        + "这里不返回空表：空表会被模组读成「附近没有玩家」，包发不出去而日志里什么都没有。");
    }
}
