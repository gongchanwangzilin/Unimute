package net.minecraftforge.network;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import io.netty.buffer.Unpooled;
import net.minecraft.class_1297;
import net.minecraft.class_2540;

/**
 * 上游 Forge 的内建游玩期消息族（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.network.PlayMessages}）。上游这一类不是给模组「调」的，而是给模组「链接」的：
 * 模组把处理器写成 {@code handle(PlayMessages.SpawnEntity message, Supplier<Context> ctx)}，
 * 于是 {@code PlayMessages$SpawnEntity} 这个名字出现在<b>模组方法的描述符</b>里。
 * 我们没有这个类时，解析那条方法签名就是 {@code NoClassDefFoundError}——症状落在模组身上。
 *
 * <p>实证（这不是推测）：{@code create-1.20.1-6.0.8} 的
 * {@code com/simibubi/create/content/logistics/box/PackageEntity#spawn} 签名是
 * {@code (Lnet/minecraftforge/network/PlayMessages$SpawnEntity;Lnet/minecraft/world/level/Level;)...}，
 * 类体里逐条 {@code invokevirtual} 了六个取值器。
 *
 * <p><b>本类实现的语义取自上游字节码</b>（{@code javap -p -c} 逐条对照），与上游的差异只有两类，
 * 每类都写在对应成员上：①握手段还没落地，任何需要真实连接/客户端世界的方法抛
 * {@link UnsupportedOperationException}，不返回假值；②上游 {@code SpawnEntity} 由实体构造的那条路
 * 是<b>包内私有</b>（只在 {@code handle} 里用），我们没提供——不提供的是私有面，公开面一个不少。
 */
public class PlayMessages {

    public PlayMessages() {
    }

    /**
     * 上游 {@code PlayMessages.SpawnEntity}：实体生成的线上形态。
     *
     * <p><b>已实现</b>（与上游逐字节一致）：{@link #decode}、{@link #encode}（{@code entity == null} 那一支）、
     * 全部取值器。{@link #decode} 的读取次序与上游一致：
     * {@code varint typeId → int entityId → UUID(两个 long) → 三个 double 坐标 → 三个 byte 朝向 → 三个 short 速度 → 附加数据块}；
     * 附加数据块是「先 {@code varint} 长度、再那么多字节」，长度 ≤ 0 时给空缓冲——这是上游
     * {@code readSpawnDataPacket} 的原样形态。
     *
     * <p><b>未实现、且显式抛</b>：{@link #handle}（要 {@code LogicalSidedProvider} 与客户端 {@code ClientLevel}
     * 在客户端世界里造实体，这两样都不在本包）；{@link #encode} 里 {@code entity != null} 那一支
     * （要 {@code net.minecraftforge.entity.IEntityAdditionalSpawnData} 写附加数据）。两处都抛
     * {@link UnsupportedOperationException} 并写清缺什么——返回假值会让模组按错的前提往下走。
     */
    public static class SpawnEntity {

        private final class_1297 entity;

        private final int typeId;

        private final int entityId;

        private final UUID uuid;

        private final double posX;

        private final double posY;

        private final double posZ;

        private final byte pitch;

        private final byte yaw;

        private final byte headYaw;

        private final int velX;

        private final int velY;

        private final int velZ;

        private final class_2540 buf;

        /**
         * 上游私有构造（{@code decode} 用）：实体字段固定为 {@code null}，其余逐字段赋值。
         * 上游这条构造也是把 {@code entity} 置 {@code null} 的（{@code javap -c}：第 5 条 {@code aconst_null}）。
         */
        private SpawnEntity(int typeId, int entityId, UUID uuid, double posX, double posY, double posZ,
                byte pitch, byte yaw, byte headYaw, int velX, int velY, int velZ, class_2540 buf) {
            this.entity = null;
            this.typeId = typeId;
            this.entityId = entityId;
            this.uuid = uuid;
            this.posX = posX;
            this.posY = posY;
            this.posZ = posZ;
            this.pitch = pitch;
            this.yaw = yaw;
            this.headYaw = headYaw;
            this.velX = velX;
            this.velY = velY;
            this.velZ = velZ;
            this.buf = buf;
        }

        /** 上游：写线上形态。字段次序与 {@link #decode} 严格对称。 */
        public static void encode(SpawnEntity message, class_2540 buf) {
            Objects.requireNonNull(message, "message");
            Objects.requireNonNull(buf, "buf");
            if (message.entity != null) {
                throw new UnsupportedOperationException(
                        "PlayMessages$SpawnEntity.encode 的实体分支未实现：上游要调用 "
                                + "net.minecraftforge.entity.IEntityAdditionalSpawnData#writeSpawnData，"
                                + "那个类型不在本加载器的垫片范围内；没有实体就没有附加数据可写");
            }
            buf.method_10804(message.typeId);
            buf.writeInt(message.entityId);
            buf.writeLong(message.uuid.getMostSignificantBits());
            buf.writeLong(message.uuid.getLeastSignificantBits());
            buf.writeDouble(message.posX);
            buf.writeDouble(message.posY);
            buf.writeDouble(message.posZ);
            buf.writeByte(message.pitch);
            buf.writeByte(message.yaw);
            buf.writeByte(message.headYaw);
            buf.writeShort(message.velX);
            buf.writeShort(message.velY);
            buf.writeShort(message.velZ);
            buf.method_10804(0);
        }

        /** 上游：读线上形态，次序与 {@link #encode} 对称。 */
        public static SpawnEntity decode(class_2540 buf) {
            Objects.requireNonNull(buf, "buf");
            return new SpawnEntity(buf.method_10816(), buf.readInt(),
                    new UUID(buf.readLong(), buf.readLong()),
                    buf.readDouble(), buf.readDouble(), buf.readDouble(),
                    buf.readByte(), buf.readByte(), buf.readByte(),
                    buf.readShort(), buf.readShort(), buf.readShort(),
                    readSpawnDataPacket(buf));
        }

        /** 上游 {@code readSpawnDataPacket}：读一个长度前缀的附加数据块；长度 ≤ 0 给空缓冲。 */
        private static class_2540 readSpawnDataPacket(class_2540 buf) {
            int length = buf.method_10816();
            class_2540 data = new class_2540(Unpooled.buffer());
            if (length > 0) {
                data.writeBytes(buf, length);
            }
            return data;
        }

        /**
         * 上游：把「造实体」这件事排到主线程。
         *
         * @throws UnsupportedOperationException 恒抛：上游体内要取 {@code LogicalSidedProvider.CLIENTWORLD}
         *     拿到客户端世界、再在 {@code ClientLevel} 里造实体；这两样都不在本包，也不在本加载器已落地的
         *     范围内。抛而不是空转——空转等于「包收了、什么都没发生」，模组与玩家都会以为功能在。
         */
        public static void handle(SpawnEntity message, Supplier<NetworkEvent.Context> ctx) {
            Objects.requireNonNull(message, "message");
            Objects.requireNonNull(ctx, "ctx");
            throw new UnsupportedOperationException(
                    "PlayMessages$SpawnEntity.handle 未实现：上游要用 net.minecraftforge.common.util.LogicalSidedProvider "
                            + "取客户端世界并在 ClientLevel 中按 typeId 造实体；本条消息不由本加载器派发");
        }

        /** 上游：由实体物件反推出的那个 Entity；{@code decode} 路径上是 {@code null}（上游相同）。 */
        public class_1297 getEntity() {
            return entity;
        }

        public int getTypeId() {
            return typeId;
        }

        public int getEntityId() {
            return entityId;
        }

        public UUID getUuid() {
            return uuid;
        }

        public double getPosX() {
            return posX;
        }

        public double getPosY() {
            return posY;
        }

        public double getPosZ() {
            return posZ;
        }

        public byte getPitch() {
            return pitch;
        }

        public byte getYaw() {
            return yaw;
        }

        public byte getHeadYaw() {
            return headYaw;
        }

        public int getVelX() {
            return velX;
        }

        public int getVelY() {
            return velY;
        }

        public int getVelZ() {
            return velZ;
        }

        public class_2540 getAdditionalData() {
            return buf;
        }
    }
}
