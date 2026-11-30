package net.minecraftforge.items.wrapper;

import com.google.common.base.Preconditions;
import net.minecraft.class_1799;
import net.minecraftforge.items.IItemHandlerModifiable;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.items.wrapper.RangedWrapper}：
 * 把另一个 {@link IItemHandlerModifiable} 的一段落出来，对外只暴露这段槽，下标自动平移。
 *
 * <p>{@code minSlot} 含、{@code maxSlotExclusive} 不含，所以 {@link #getSlots()} = 差值。
 * 越界行为逐条照上游：读返回空栈、写忽略、插入原样退回、取出空栈、容量为 0、接受性为 false。
 * 这里的「忽略」是上游的约定（范围外的槽属于别的 wrapper，不是错误），不是我们吞掉了错误。
 *
 * <p><b>照抄下来的一处不对称</b>：{@code checkSlot} 只判上界 {@code localSlot + minSlot < maxSlot}，
 * 不判下界，负下标会原样平移给被包的容器（真容器会在自己那一侧抛越界，或被读成空槽）。
 * 上游就是这个形态，改它会改变模组看到的边界行为，所以保留并记在这里。
 *
 * <p><b>已核的名字</b>：只用到 {@code class_1799.field_8037}（{@code ItemStack.EMPTY}）与我们自己的
 * {@link IItemHandlerModifiable}，没有被映射的遗留成员名。
 */
public class RangedWrapper implements IItemHandlerModifiable {

    private final IItemHandlerModifiable compose;
    private final int minSlot;
    private final int maxSlot;

    public RangedWrapper(IItemHandlerModifiable compose, int minSlot, int maxSlotExclusive) {
        Preconditions.checkArgument(maxSlotExclusive > minSlot, "Max slot must be greater than min slot");
        this.compose = compose;
        this.minSlot = minSlot;
        this.maxSlot = maxSlotExclusive;
    }

    @Override
    public int getSlots() {
        return maxSlot - minSlot;
    }

    @Override
    public class_1799 getStackInSlot(int slot) {
        if (checkSlot(slot)) {
            return compose.getStackInSlot(slot + minSlot);
        }

        return class_1799.field_8037;
    }

    @Override
    public class_1799 insertItem(int slot, class_1799 stack, boolean simulate) {
        if (checkSlot(slot)) {
            return compose.insertItem(slot + minSlot, stack, simulate);
        }

        return stack;
    }

    @Override
    public class_1799 extractItem(int slot, int amount, boolean simulate) {
        if (checkSlot(slot)) {
            return compose.extractItem(slot + minSlot, amount, simulate);
        }

        return class_1799.field_8037;
    }

    @Override
    public void setStackInSlot(int slot, class_1799 stack) {
        if (checkSlot(slot)) {
            compose.setStackInSlot(slot + minSlot, stack);
        }
    }

    @Override
    public int getSlotLimit(int slot) {
        if (checkSlot(slot)) {
            return compose.getSlotLimit(slot + minSlot);
        }

        return 0;
    }

    @Override
    public boolean isItemValid(int slot, class_1799 stack) {
        if (checkSlot(slot)) {
            return compose.isItemValid(slot + minSlot, stack);
        }

        return false;
    }

    private boolean checkSlot(int localSlot) {
        return localSlot + minSlot < maxSlot;
    }
}
