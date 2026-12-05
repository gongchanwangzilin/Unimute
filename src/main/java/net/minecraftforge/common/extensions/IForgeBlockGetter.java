package net.minecraftforge.common.extensions;

import net.minecraft.class_1922;
import net.minecraft.class_1937;
import net.minecraft.class_2338;
import net.minecraft.class_2586;
import net.minecraft.class_2818;
import net.minecraft.class_2791;
import net.minecraft.class_2821;
import net.minecraft.class_4076;
import net.minecraftforge.client.model.data.ModelDataManager;

/**
 * Forge 给 {@code BlockGetter} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeBlockGetter}）。
 *
 * <p><b>为什么这个接口必须存在</b>：注入表把 {@code net.minecraft.class_1922}（{@code BlockGetter}）与这里对上。
 * 模组在<b>区块加载中</b>读方块实体时用的是 {@code getExistingBlockEntity(pos)}：原版
 * {@code Level#getBlockEntity(BlockPos)} 在方块实体还没放进世界时会<b>新建一个</b>，而世界加载期那一步会
 * 把一个从没被放置过的实例喂给模组——这正是本接口要挡的。
 *
 * <p><b>依据</b>：上游 sources（{@code forge-1.20.1-47.4.28-sources.jar}，只作阅读依据）；
 * 类名/成员名经 {@code libs/maps} 的 Tiny 表机械翻成 intermediary。声明面与 universal jar 的成员表对齐（2 条）。
 *
 * <p><b>实现照上游</b>：三种接收者各走各的路——{@code Level} 先按区块是否加载短路，再取该区块的
 * {@code getBlockEntities().get(pos)}；{@code LevelChunk} 直接查同一个表；{@code ImposterProtoChunk} 先取
 * 包着的那个区块再查表；其余回落原版 {@code getBlockEntity(pos)}。
 * 上游那两处写的是 {@code getExistingBlockEntity(...)}，那是 {@code IForgeLevelChunk} 上的同名默认方法
 * （本族下一批才落）；它的实现就是 {@code getBlockEntities().get(pos)}，所以这里展开成同一个调用——
 * **语义等价，不是降级**：两条路径读的是同一个字段。
 *
 * <p><b>为什么这里绝不回落到 {@code Level#getBlockEntity}</b>：这个接口存在的唯一理由就是「查有没有」不能变成
 * 「造一个出来」。原版 {@code Level#getBlockEntity(pos)} 在方块还没有实例时会<b>现场新建一个</b>，世界加载期那一步
 * 会把一个从没被放进世界的实例交给模组——模组随后把它当已存在的方块实体改状态、写 NBT，症状却落在别处。
 * 所以本接口的三条路径全都只读既有实例：区块未加载 → {@code null}；能取到区块 → 查它的方块实体表；
 * 取不到表（{@code ProtoChunk} 这类） → **带码抛**。宁可让调用方拿到一行可归因的拒绝，也不给它一种
 * 「看起来查到了、其实是我们刚造出来的」的返回。
 *
 * <p><b>会抛的成员</b>：{@link #getExistingBlockEntity} 在区块类型既不是 {@code LevelChunk} 也不是
 * {@code ImposterProtoChunk} 时抛 {@code BLOCK_EXTENSION_UNIMPLEMENTED}（理由同上：上游读的是补丁进
 * {@code ChunkAccess} 的成员，我们没有成员注入；回落就会走到「造一个出来」那条路）。
 * {@link #getModelDataManager()} 不抛：上游默认返回 {@code null}，语义是「这个接收者没有模型数据管理器」
 * （服务端就是这一种），不是占位——返回非 {@code null} 才是错。
 */
public interface IForgeBlockGetter {

    /** 上游 {@code private BlockGetter self()}：{@code (BlockGetter)this}。 */
    @SuppressWarnings("unchecked")
    private class_1922 self() {
        return (class_1922) (Object) this;
    }

    /**
     * 给定位置上<b>已经存在</b>的方块实体；不存在返回 {@code null}（不新建）。
     *
     * <p>{@code Level} 那一路先判「这个区块在这条 x/z 上加载了吗」——没加载就不查，避免我们自己去加载一个
     * 区块（那是副作用，且在世界加载期会递归）。
     */
    default class_2586 getExistingBlockEntity(class_2338 pos) {
        if (this instanceof class_1937 level) {
            if (!level.method_8393(class_4076.method_18675(pos.method_10263()),
                    class_4076.method_18675(pos.method_10260()))) {
                return null;
            }
            return existingInChunk(level.method_22350(pos), pos);
        } else if (this instanceof class_2818 chunk) {
            return chunk.method_12214().get(pos);
        } else if (this instanceof class_2821 chunk) {
            return chunk.method_12240().method_12214().get(pos);
        }
        return self().method_8321(pos);
    }

    /**
     * 区块里<b>已经存在</b>的方块实体。
     *
     * <p>上游在这一格写的是 {@code ChunkAccess#getExistingBlockEntity}——那是 Forge 补丁进
     * {@code ChunkAccess} 的<b>成员</b>（不是接口默认方法），本宿主不做成员注入，所以这里按接收者的真实类型
     * 展开：{@code LevelChunk} 与 {@code ImposterProtoChunk} 走同一个 {@code getBlockEntities().get(pos)}
     * （上游那条补丁成员读的就是这张表）。
     *
     * <p>其余 {@code ChunkAccess} 子类（{@code ProtoChunk} 这类正在加载、还没挂到世界上的区块）我们无法
     * 在不新建方块实体的前提下取到它——**带码抛，不返回 {@code null} 也不回落到会新建的
     * {@code Level#getBlockEntity}**：前者会让模组以为「这里没有方块实体」，后者正是这个接口要挡的事。
     */
    private static class_2586 existingInChunk(class_2791 chunk, class_2338 pos) {
        if (chunk instanceof class_2818 levelChunk) {
            return levelChunk.method_12214().get(pos);
        }
        if (chunk instanceof class_2821 imposter) {
            return imposter.method_12240().method_12214().get(pos);
        }
        throw new UnsupportedOperationException(
                "BLOCK_EXTENSION_UNIMPLEMENTED: IForgeBlockGetter#getExistingBlockEntity —— 当前区块类型是 "
                        + chunk.getClass().getName()
                        + "；上游走的是补丁进 ChunkAccess 的成员，本宿主无成员注入，且回落到 Level#getBlockEntity 会新建方块实体");
    }

    /**
     * 这个 level 的模型数据管理器；服务端（没有模型）上游恒返回 {@code null}。
     */
    default ModelDataManager getModelDataManager() {
        return null;
    }
}
