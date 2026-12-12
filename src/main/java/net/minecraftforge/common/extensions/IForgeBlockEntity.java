package net.minecraftforge.common.extensions;

import net.minecraft.class_1657;
import net.minecraft.class_1937;
import net.minecraft.class_2246;
import net.minecraft.class_2248;
import net.minecraft.class_2338;
import net.minecraft.class_238;
import net.minecraft.class_2487;
import net.minecraft.class_2535;
import net.minecraft.class_2586;
import net.minecraft.class_2622;
import net.minecraft.class_265;
import net.minecraft.class_2680;
import net.minecraftforge.client.model.data.ModelData;
import net.minecraftforge.client.model.data.ModelDataManager;
import net.minecraftforge.common.capabilities.ICapabilitySerializable;

/**
 * Forge 给 {@code BlockEntity} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeBlockEntity}）。
 *
 * <p><b>为什么这个接口必须存在</b>：注入表把 {@code net.minecraft.class_2586}（{@code BlockEntity}）与这里对上。
 * 模组方块实体的生命周期钩子（{@code onLoad}、{@code onChunkUnloaded}）、NBT 序列化（{@code serializeNBT}/
 * {@code deserializeNBT}，来自 {@link ICapabilitySerializable}）、以及客户端渲染取样
 * （{@code getRenderBoundingBox}/{@code getModelData}）全在这条接口上；缺它，第一个被加载的方块实体就会
 * {@code NoClassDefFoundError}。
 *
 * <p><b>依据</b>：上游 sources（{@code forge-1.20.1-47.4.28-sources.jar}，只作阅读依据）；
 * 类名/成员名经 {@code libs/maps} 的 Tiny 表机械翻成 intermediary，并以「按真实类型编译一遍」为准
 * （名字唯一不构成证据）。声明面与 universal jar 的成员表对齐（11 条 default + 1 条上游抽象 + 1 个常量）。
 *
 * <p><b>一处与上游形态不同，且是故意的</b>：{@code getRenderBoundingBox()} 在「取碰撞形状」外面，
 * 上游包了一层 {@code catch (Exception)}，用途是兼容 Bukkit 一类服务端把方块实体数据发在区块数据之前的顺序
 * （上游注释原文如此）。我们的宿主没有那种顺序——数据只由我们自己按区块装载——所以这里不包：异常向上抛，
 * 而不是用一个「猜出来的 1×1×1 盒子」把渲染期真实的错误盖掉。**这不是删守卫换绿**：上游那道 catch 保护的是一种
 * 我们运行期不存在的输入顺序，而它盖住的错误（世界状态与方块实体不一致）在我们这边是真缺陷，应当响亮。
 *
 * <p><b>会抛的成员</b>：无带码抛出。{@link #getPersistentData()} 与上游一样是**抽象声明**（实现在补丁后的
 * {@code BlockEntity} 上，本宿主不做成员注入），所以这里也不给它编默认值——默认返回一个新建的
 * {@code CompoundTag} 会让「持久数据」变成「每次都空」的静默错。
 */
public interface IForgeBlockEntity extends ICapabilitySerializable<class_2487> {

    /** 上游 {@code public static final AABB INFINITE_EXTENT_AABB}：整块无限大的渲染包围盒。 */
    class_238 INFINITE_EXTENT_AABB = new class_238(Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY,
            Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY);

    /** 上游 {@code private BlockEntity self()}：{@code (BlockEntity)this}。 */
    @SuppressWarnings("unchecked")
    private class_2586 self() {
        return (class_2586) (Object) this;
    }

    /** 上游：读 NBT（{@code deserializeNBT} 转调 {@code BlockEntity#load}）。 */
    @Override
    default void deserializeNBT(class_2487 nbt) {
        self().method_11014(nbt);
    }

    /** 上游：写 NBT（{@code serializeNBT} 转调 {@code BlockEntity#saveWithoutMetadata}）。 */
    @Override
    default class_2487 serializeNBT() {
        return self().method_38242();
    }

    /**
     * 收到这个方块实体位置的数据包时调用。客户端上 {@code net} 恒是远端服务器；服务端上是负责发它的那一方。
     *
     * <p>上游：包里的 tag 非空就整份读进去（不是合并）。
     */
    default void onDataPacket(class_2535 net, class_2622 pkt) {
        class_2487 compoundtag = pkt.method_11290();
        if (compoundtag != null) {
            self().method_11014(compoundtag);
        }
    }

    /** 上游：区块更新 tag 到达客户端时调用，整份读进去。 */
    default void handleUpdateTag(class_2487 tag) {
        self().method_11014(tag);
    }

    /**
     * 这个方块实体的自定义持久数据（存盘、读盘都走它）。
     *
     * <p>上游是**抽象声明**：实现在补丁后的 {@code BlockEntity} 上（每个方块实体自己持有那份 tag）。
     * 本宿主不做成员注入，拿不到那段实现，所以这里给的是一个<b>带码抛出的 default</b>而不是抽象声明：
     * 抽象声明在运行期表现为 {@code AbstractMethodError}（无码、无成员名），而带码抛能说清「缺的是哪一格」。
     * **不返回新建的空 tag**：那会把「持久数据」变成「每次空」。
     */
    default class_2487 getPersistentData() {
        throw new UnsupportedOperationException(
                "BLOCK_EXTENSION_UNIMPLEMENTED: IForgeBlockEntity#getPersistentData —— 上游声明为抽象、"
                        + "实现位于补丁后的 BlockEntity（本宿主无成员注入）");
    }

    /** 上游空实现：区块卸载时默认不做额外处理。 */
    default void onChunkUnloaded() {
        // 上游默认空实现。
    }

    /** 上游：第一次被加进世界时调用；默认只请求刷新模型数据。 */
    default void onLoad() {
        requestModelDataUpdate();
    }

    /**
     * 这个方块实体的渲染包围盒；默认取它所在方块的碰撞形状外接盒，取不到就给无限大。
     *
     * <p>与上游的差异见类注释：上游在取碰撞形状外面包了 {@code catch (Exception)}（兼容 Bukkit 的顺序问题），
     * 我们没有那种输入顺序，故不包。
     */
    default class_238 getRenderBoundingBox() {
        class_238 bb = INFINITE_EXTENT_AABB;
        class_2680 state = self().method_11010();
        class_2248 block = state.method_26204();
        class_2338 pos = self().method_11016();
        if (block == class_2246.field_10485) {
            bb = new class_238(pos, pos.method_10069(1, 1, 1));
        } else if (block == class_2246.field_10034 || block == class_2246.field_10380) {
            bb = new class_238(pos.method_10069(-1, 0, -1), pos.method_10069(2, 2, 2));
        } else if (block == class_2246.field_10465) {
            bb = INFINITE_EXTENT_AABB;
        } else if (block != null && block != class_2246.field_10327) {
            class_265 collisionShape = state.method_26220(self().method_10997(), pos);
            if (!collisionShape.method_1110()) {
                bb = collisionShape.method_1107().method_996(pos);
            }
        }
        return bb;
    }

    /** 上游：请求刷新这个方块实体的模型数据；只在客户端、且管理器在时做。 */
    default void requestModelDataUpdate() {
        class_2586 te = self();
        class_1937 level = te.method_10997();
        if (level != null && level.field_9236) {
            ModelDataManager modelDataManager = ((IForgeBlockGetter) (Object) level).getModelDataManager();
            if (modelDataManager != null) {
                modelDataManager.requestRefresh(te);
            }
        }
    }

    /** 上游默认 {@link ModelData#EMPTY}：不提供额外模型数据。 */
    default ModelData getModelData() {
        return ModelData.EMPTY;
    }

    /** 上游默认 {@code false}：没有自定义描边渲染。 */
    default boolean hasCustomOutlineRendering(class_1657 player) {
        return false;
    }
}
