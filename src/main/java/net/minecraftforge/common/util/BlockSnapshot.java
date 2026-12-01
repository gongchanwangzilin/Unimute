package net.minecraftforge.common.util;

import java.util.Objects;
import net.minecraft.class_1936;
import net.minecraft.class_1937;
import net.minecraft.class_2248;
import net.minecraft.class_2338;
import net.minecraft.class_2487;
import net.minecraft.class_2586;
import net.minecraft.class_2680;
import net.minecraft.class_5321;

/**
 * 一块方块的「快照」（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.common.util.BlockSnapshot}，上游源码
 * {@code MCForge-1.20.1/src/main/java/net/minecraftforge/common/util/BlockSnapshot.java}）。
 *
 * <p><b>为什么由我们提供</b>：{@code BlockEvent.BreakEvent} 一族（实测 10 个类引用）在取消破坏时会
 * {@code snapshot.restore()} 把方块放回去；类型不在，模组在链接期就断。
 *
 * <p><b>与上游的一处差异，不藏</b>：上游把世界存成 {@code WeakReference}，取值时若已被回收，
 * 就去问 {@code ServerLifecycleHooks.getCurrentServer().getLevel(dim)} 重新拿一份。我们没有
 * {@code ServerLifecycleHooks}（上游服务端生命周期那一层还没实现），所以这里**持有强引用**：
 * 快照的生命周期本来就短（取消一次破坏、放回去），持强引用换来的是「不会在重放时被回收成 AIR」——
 * 上游那条重取路径存在的意义正是防这个，我们改成从一开始就不会丢。
 *
 * <p>其余语义逐行照上游：{@link #restoreToLocation} 的两次 {@code setBlock}、{@code force==false} 且
 * 当前方块已被换过时返回 {@code false}、{@code notifyNeighbors} 决定 {@code UPDATE_ALL} 还是
 * {@code UPDATE_CLIENTS}、以及 {@code getBlockEntity} 重建实体时用 {@code loadStatic}。
 * upstream: Forge 47.4.28 {@code net.minecraftforge.common.util.BlockSnapshot}。
 * {@code equals}(Object) 里的 {@code obj == null || getClass() != obj.getClass()} 是上游原写法，
 * 也是 {@code equals} 的规范形态（返回 false 即「不相等」，不是静默降级）；不得改成 Optional 或抽掉守卫。
 */
public class BlockSnapshot {

    private final class_5321<?> dim;
    private final class_2338 pos;
    private final int flags;
    private final class_2680 block;
    private final class_2487 nbt;
    private final class_1936 level;

    private BlockSnapshot(class_5321<?> dim, class_1936 level, class_2338 pos,
            class_2680 state, class_2487 nbt, int flags) {
        this.dim = Objects.requireNonNull(dim, "dim");
        this.level = Objects.requireNonNull(level, "level");
        this.pos = pos.method_10062();
        this.block = Objects.requireNonNull(state, "state");
        this.flags = flags;
        this.nbt = nbt;
    }

    /** 抓一份快照（上游默认 flags = 3）。 */
    public static BlockSnapshot create(class_5321<?> dim, class_1936 world, class_2338 pos) {
        return create(dim, world, pos, 3);
    }

    /** 抓一份快照：状态取自世界当前值，方块实体整份 NBT 一起存。 */
    public static BlockSnapshot create(class_5321<?> dim, class_1936 world, class_2338 pos, int flag) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(pos, "pos");
        return new BlockSnapshot(dim, world, pos, world.method_8320(pos),
                getBlockEntityTag(world.method_8321(pos)), flag);
    }

    private static class_2487 getBlockEntityTag(class_2586 te) {
        return te == null ? null : te.method_38242();
    }

    /** 这个世界位置**现在**是什么方块。 */
    public class_2680 getCurrentBlock() {
        return level.method_8320(pos);
    }

    /** 快照来自的那个世界（上游是弱引用 + 重取，见类说明）。 */
    public class_1936 getLevel() {
        return level;
    }

    /** 快照时那个方块的状态。 */
    public class_2680 getReplacedBlock() {
        return block;
    }

    /** 快照里那份方块实体；没有 NBT 时给 {@code null}（上游同样如此）。 */
    public class_2586 getBlockEntity() {
        return getTag() != null ? class_2586.method_11005(pos, getReplacedBlock(), getTag()) : null;
    }

    /** 把方块放回去（不强制、通知邻居：上游默认）。 */
    public boolean restore() {
        return restore(false);
    }

    /** 把方块放回去（force 决定当前方块已被换掉时是否覆盖）。 */
    public boolean restore(boolean force) {
        return restore(force, true);
    }

    /** 把方块放回去。 */
    public boolean restore(boolean force, boolean notifyNeighbors) {
        return restoreToLocation(level, pos, force, notifyNeighbors);
    }

    /**
     * 把快照放回指定位置。
     *
     * <p>上游在这里写了两遍 {@code setBlock}（先 force 分支、再无条件一遍）；这里保持同一形态——
     * 少写一遍会让「force 且当前方块相同」那一路少一次更新通知，行为与上游分叉。
     */
    public boolean restoreToLocation(class_1936 world, class_2338 target, boolean force, boolean notifyNeighbors) {
        Objects.requireNonNull(world, "world");
        Objects.requireNonNull(target, "target");
        class_2680 current = getCurrentBlock();
        class_2680 replaced = getReplacedBlock();
        int updateFlags = notifyNeighbors ? class_2248.field_31027 : class_2248.field_31028;

        if (current != replaced) {
            if (force) {
                world.method_8652(target, replaced, updateFlags);
            } else {
                return false;
            }
        }
        world.method_8652(target, replaced, updateFlags);
        if (world instanceof class_1937 serverLevel) {
            serverLevel.method_8413(target, current, replaced, updateFlags);
        }
        if (getTag() != null) {
            class_2586 te = world.method_8321(target);
            if (te != null) {
                te.method_11014(getTag());
                te.method_5431();
            }
        }
        return true;
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == this) {
            return true;
        }
        if (obj == null || getClass() != obj.getClass()) {
            return false;
        }
        BlockSnapshot other = (BlockSnapshot) obj;
        return dim.equals(other.dim)
                && pos.equals(other.pos)
                && block == other.block
                && flags == other.flags
                && Objects.equals(nbt, other.nbt);
    }

    @Override
    public int hashCode() {
        int hash = 7;
        hash = 73 * hash + dim.hashCode();
        hash = 73 * hash + pos.hashCode();
        hash = 73 * hash + block.hashCode();
        hash = 73 * hash + flags;
        hash = 73 * hash + Objects.hashCode(getTag());
        return hash;
    }

    @Override
    public String toString() {
        return "BlockSnapshot[" + "World:" + dim.method_29177() + ',' + "Pos: " + pos + ',' + "State: " + block
                + ',' + "Flags: " + flags + ',' + "NBT: " + (nbt == null ? "null" : nbt) + ']';
    }

    public class_2338 getPos() {
        return pos;
    }

    public int getFlag() {
        return flags;
    }

    public class_2487 getTag() {
        return nbt;
    }
}
