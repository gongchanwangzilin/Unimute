package net.minecraftforge.items.wrapper;

import net.minecraft.class_1263;
import net.minecraft.class_1657;
import net.minecraft.class_1799;
import net.minecraftforge.items.IItemHandlerModifiable;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.items.wrapper.RecipeWrapper}：
 * 把 {@link IItemHandlerModifiable} 包成原版的 {@code Container}，好让原版配方匹配那套按
 * {@code Container} 取槽的代码读到物品。
 *
 * <p>1.20.1 的原版类型就是 {@code net.minecraft.world.Container}（intermediary {@code class_1263}）。
 * **任务书里提到的 {@code class_8786}（{@code RecipeInput}）在 1.20.1 的 intermediary jar 里不存在**，
 * 那是 1.20.2 之后的类型；所以这里按实际存在的 {@code class_1263} 写。
 *
 * <p><b>语义照上游</b>：
 * <ul>
 *   <li>{@code removeItem} 直接在被包容器的堆上 {@code split}，因此会**就地改掉**那个槽——上游如此；</li>
 *   <li>{@code removeItemNoUpdate} 先取再写空栈，走的是被包容器的写入口；</li>
 *   <li>文末五个成员（{@code getMaxStackSize}/{@code setChanged}/{@code stillValid}/{@code startOpen}/
 *       {@code stopOpen}）上游注释写明「原版配方面不会调用它们」，返回值取上游的中性值；
 *       这不是我们伪造的结果，而是上游对这些「配方匹配用不到」的成员给出的固定答复。</li>
 * </ul>
 *
 * <p><b>已核的名字</b>（{@code mojmap-intermediary-a577a487} 成员行 + {@code javap} 两两对齐）：
 * {@code getContainerSize}=`method_5439`、{@code isEmpty}=`method_5442`、{@code getItem}=`method_5438`、
 * {@code removeItem}=`method_5434`、{@code removeItemNoUpdate}=`method_5441`、{@code setItem}=`method_5447`、
 * {@code canPlaceItem}=`method_5437`、{@code getMaxStackSize}=`method_5444`、{@code setChanged}=`method_5431`、
 * {@code stillValid}=`method_5443`、{@code startOpen}=`method_5435`、{@code stopOpen}=`method_5432`；
 * {@code clearContent}=`method_5448`（来自父接口 {@code class_3829} / {@code Clearable}）。
 */
public class RecipeWrapper implements class_1263 {

    protected final IItemHandlerModifiable inv;

    public RecipeWrapper(IItemHandlerModifiable inv) {
        this.inv = inv;
    }

    /** 容器大小：等于被包容器的槽位数。 */
    @Override
    public int method_5439() {
        return inv.getSlots();
    }

    /** 第 {@code slot} 个槽的物品——是被包容器的那一份引用，不是拷贝。 */
    @Override
    public class_1799 method_5438(int slot) {
        return inv.getStackInSlot(slot);
    }

    /** 从槽里切走 {@code count} 个并返回切下来的那份；空槽给空栈。切的是容器里真实的堆。 */
    @Override
    public class_1799 method_5434(int slot, int count) {
        class_1799 stack = inv.getStackInSlot(slot);
        return stack.method_7960() ? class_1799.field_8037 : stack.method_7971(count);
    }

    /** 直接覆盖某个槽。 */
    @Override
    public void method_5447(int slot, class_1799 stack) {
        inv.setStackInSlot(slot, stack);
    }

    /** 把这个槽整个取走（先读、再写空栈），返回取走的那一份。 */
    @Override
    public class_1799 method_5441(int index) {
        class_1799 s = method_5438(index);
        if (s.method_7960()) {
            return class_1799.field_8037;
        }
        method_5447(index, class_1799.field_8037);
        return s;
    }

    /** 所有槽都空才叫空。 */
    @Override
    public boolean method_5442() {
        for (int i = 0; i < inv.getSlots(); i++) {
            if (!inv.getStackInSlot(i).method_7960()) {
                return false;
            }
        }
        return true;
    }

    /** 这个槽收不收这种物品：交给被包容器的接受性判断。 */
    @Override
    public boolean method_5437(int slot, class_1799 stack) {
        return inv.isItemValid(slot, stack);
    }

    /** 清空全部槽。 */
    @Override
    public void method_5448() {
        for (int i = 0; i < inv.getSlots(); i++) {
            inv.setStackInSlot(i, class_1799.field_8037);
        }
    }

    // 以下五个成员原版配方面不调用（上游注释原文如此）；返回值取上游的中性值，不参与任何判断。
    @Override
    public int method_5444() {
        return 0;
    }

    @Override
    public void method_5431() {
        // 上游为空方法：配方匹配不改容器版本，没有要通知的一方。
    }

    @Override
    public boolean method_5443(class_1657 player) {
        return false;
    }

    @Override
    public void method_5435(class_1657 player) {
        // 上游为空方法：配方匹配不打开界面。
    }

    @Override
    public void method_5432(class_1657 player) {
        // 上游为空方法：配方匹配不关闭界面。
    }
}
