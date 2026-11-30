package net.minecraftforge.items;

import java.util.Objects;
import net.minecraft.class_1263;
import net.minecraft.class_1277;
import net.minecraft.class_1657;
import net.minecraft.class_1735;
import net.minecraft.class_1799;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.items.SlotItemHandler}：
 * 把「GUI 槽位」这件事接到 {@link IItemHandler} 上。
 *
 * <p><b>为什么需要它</b>：原版 {@code class_1735}（{@code Slot}）只认 {@code class_1263}（{@code Container}），
 * 而 Forge 生态的容器多半只实现 {@link IItemHandler}。这个类就是那一层桥：读走
 * {@link IItemHandler#getStackInSlot(int)}，写走 {@link IItemHandlerModifiable#setStackInSlot}，
 * 增删走 {@code insertItem}/{@code extractItem}。
 *
 * <p><b>父类的 {@code container} 是死的</b>：上游为了能调 {@code super(...)} 塞了一个零槽的
 * {@link class_1277}（{@code SimpleContainer}）当占位，所有成员都覆写成直连 handler，
 * 所以那个占位容器永远不被读写。这里照抄同一个做法——它的唯一作用是满足父类构造签名。
 *
 * <p><b>读不 copy</b>：{@link #getItem()} 直接返回 handler 槽里那个 {@code class_1799} 对象本身。
 * 槽位读出来是给渲染和拖拽用的，复制一份会让「GUI 上看到的那堆」与「容器里的那堆」变成两个对象。
 *
 * <p><b>已核的名字</b>（{@code mojmap-intermediary-a577a487.tiny} 的成员行 + {@code javap} 两两对齐）：
 * {@code Slot#getItem}=`method_7677`、{@code set}=`method_7673`、{@code mayPlace}=`method_7680`、
 * {@code remove}=`method_7671`、{@code getMaxStackSize()}=`method_7675`、
 * {@code getMaxStackSize(ItemStack)}=`method_7676`、{@code setChanged}=`method_7668`、
 * {@code onQuickCraft(ItemStack,ItemStack)}=`method_7670`、{@code mayPickup}=`method_7674`；
 * {@code Container#isEmpty}=`method_5442`；{@code ItemStack#isEmpty}=`method_7960`、
 * {@code getCount}=`method_7947`、{@code setCount}=`method_7939`、{@code copy}=`method_7972`、
 * {@code getMaxStackSize}=`method_7914`。
 *
 * <p><b>与上游的两处登记差异</b>：① 上游把 {@code isSameInventory} 整段注释掉了（它属于 Forge 对
 * {@code Slot} 本体打的补丁，不在 {@code SlotItemHandler} 自己的上游文件里生效）。我们这份 jar 的
 * {@code class_1735} 也没有该成员，所以这里把它**作为本类的普通公开方法**实现，而不是
 * {@code @Override}——mod 直接对 {@code SlotItemHandler} 实例调它才链接得上。
 * ② {@code initialize(ItemStack)} 在上游同样不是覆写（注解被注释掉），原因相同：本版 {@code class_1735}
 * 没有这个成员。它保留为普通公开方法。
 *
 * <p><b>没做的</b>：无。上游这个类的全部成员都在。
 */
public class SlotItemHandler extends class_1735 {

    /**
     * 父类构造要求的占位容器，零槽。
     *
     * <p>本类每个成员都覆写成直连 handler，所以它从不被读写；留着它只是因为 {@code class_1735}
     * 的构造器签名要一个 {@code class_1263}，且上游同样是这么占位的（同为零槽）。
     */
    private static final class_1263 EMPTY_INVENTORY = new class_1277(0);

    private final IItemHandler itemHandler;

    private final int index;

    /**
     * 建一个接在 {@code itemHandler} 第 {@code index} 个槽上的 GUI 槽位。
     *
     * @param itemHandler 非空；上游对 null 没有定义行为，而槽位的一切读写都落在它上面，所以这里直接拒
     * @param index       handler 里的槽号（同时作为父类的槽号）
     * @param xPosition   GUI 内的 x（像素）
     * @param yPosition   GUI 内的 y（像素）
     */
    public SlotItemHandler(IItemHandler itemHandler, int index, int xPosition, int yPosition) {
        super(EMPTY_INVENTORY, index, xPosition, yPosition);
        this.itemHandler = Objects.requireNonNull(itemHandler, "itemHandler：槽位的读写全落在它上面，不能缺席");
        this.index = index;
    }

    /** 空栈一律拒绝；其余交给 handler 自己的 {@link IItemHandler#isItemValid}。 */
    @Override
    public boolean method_7680(class_1799 stack) {
        return !stack.method_7960() && itemHandler.isItemValid(index, stack);
    }

    /** 直接返回 handler 槽里的对象本身（不 copy，上游同）。 */
    @Override
    public class_1799 method_7677() {
        return this.getItemHandler().getStackInSlot(index);
    }

    /**
     * 覆盖槽内容。
     *
     * <p>需要 handler 实现 {@link IItemHandlerModifiable}；没实现就按上游原样抛 {@code ClassCastException}
     * ——那是模组的接线错误，不是加载器的，包一层换个异常类型只会让报错离现场更远。
     */
    @Override
    public void method_7673(class_1799 stack) {
        ((IItemHandlerModifiable) this.getItemHandler()).setStackInSlot(index, stack);
        this.method_7668();
    }

    /**
     * 把槽内容设成 {@code stack}（上游同名成员；本版 {@code class_1735} 没有它，所以不是覆写）。
     *
     * <p>同 {@link #method_7673}：需要 handler 实现 {@link IItemHandlerModifiable}。
     */
    public void initialize(class_1799 stack) {
        ((IItemHandlerModifiable) this.getItemHandler()).setStackInSlot(index, stack);
        this.method_7668();
    }

    /**
     * 快速搬运（shift 点击一次挪多堆）时的回调：上游故意留空。
     *
     * <p>空方法是有意的语义，不是漏写——上游靠它把原版「合并两堆」的行为整个短路，
     * 让搬运完全由 handler 的 {@code insertItem}/{@code extractItem} 决定。覆写过它才需要做事。
     */
    @Override
    public void method_7670(class_1799 oldStackIn, class_1799 newStackIn) {
        // 上游此处为空方法：shift 搬运的合并逻辑由 handler 自己负责，槽位不做第二次合并。
    }

    /** 槽的堆叠上限取 handler 的 {@link IItemHandler#getSlotLimit(int)}。 */
    @Override
    public int method_7675() {
        return this.itemHandler.getSlotLimit(this.index);
    }

    /**
     * 「这堆 {@code stack} 最多还能往本槽放多少」：把槽临时清空后做一次 {@code simulate=true} 的插入，
     * 用「这一堆的上限 − 没放进去的余量」得出可容纳量，然后把槽恢复原样。
     *
     * <p>handler 不可写时退化为「当前数量 + 单纯插入能放进多少」，上游同。
     * 两条分支都只做模拟、不落任何改动。
     */
    @Override
    public int method_7676(class_1799 stack) {
        class_1799 maxAdd = stack.method_7972();
        int maxInput = stack.method_7914();
        maxAdd.method_7939(maxInput);

        IItemHandler handler = this.getItemHandler();
        class_1799 currentStack = handler.getStackInSlot(index);
        if (handler instanceof IItemHandlerModifiable) {
            IItemHandlerModifiable modifiable = (IItemHandlerModifiable) handler;
            modifiable.setStackInSlot(index, class_1799.field_8037);
            class_1799 remainder = modifiable.insertItem(index, maxAdd, true);
            modifiable.setStackInSlot(index, currentStack);
            return maxInput - remainder.method_7947();
        }
        class_1799 remainder = handler.insertItem(index, maxAdd, true);
        int current = currentStack.method_7947();
        int added = maxInput - remainder.method_7947();
        return current + added;
    }

    /** 能从本槽拿走 1 个才允许拿起（模拟抽取，不动内容）。 */
    @Override
    public boolean method_7674(class_1657 playerIn) {
        return !this.getItemHandler().extractItem(index, 1, true).method_7960();
    }

    /** 真取 {@code amount} 个：返回实际取出的那一份（上游同，交给 {@code extractItem} 判上限）。 */
    @Override
    public class_1799 method_7671(int amount) {
        return this.getItemHandler().extractItem(index, amount, false);
    }

    /** 本槽接在哪个 handler 上。 */
    public IItemHandler getItemHandler() {
        return itemHandler;
    }

    /**
     * 两个槽位是否指向同一个 handler（上游 Forge 的成员；本版 {@code class_1735} 无此成员，故不是覆写）。
     *
     * <p>按 handler 实例判身份，不看槽号：同一 handler 的不同槽会被判成「同一容器」，
     * 那正是上游 {@code Slot#isSameInventory} 的语义。
     */
    public boolean isSameInventory(class_1735 other) {
        return other instanceof SlotItemHandler sameHandler && sameHandler.getItemHandler() == this.itemHandler;
    }
}
