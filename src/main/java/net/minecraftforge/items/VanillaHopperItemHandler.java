package net.minecraftforge.items;

import java.util.Objects;
import net.minecraft.class_1799;
import net.minecraft.class_2614;
import net.minecraftforge.items.wrapper.InvWrapper;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.items.VanillaHopperItemHandler}：
 * 把原版漏斗（{@code class_2614} / {@code HopperBlockEntity}）包成 {@link IItemHandler}，
 * 并补上原版漏斗「刚变非空就进冷却」这条行为。
 *
 * <p><b>为什么需要它</b>：{@link InvWrapper} 是纯粹的容器包装，不知道漏斗那套冷却状态机。
 * 原版漏斗在物品**从空变成非空**时会给自己设 8 tick 冷却，用来避免同一 tick 内反复搬运；
 * 光把漏斗当普通容器写，就绕过了这条限制，行为与原版不一致。所以写入路径要在这里补一刀。
 *
 * <p><b>冷却为什么是 8</b>（上游注释的语义）：原版只有一处例外——漏斗→漏斗搬运时，若目标漏斗
 * 比推入方更新得晚，推入方会把目标的冷却设成 7。那一处由 {@code VanillaInventoryCodeHooks#insertStack}
 * 负责，本类只管自己这一侧，因此这里恒为 8。
 *
 * <p><b>已核的名字</b>（{@code mojmap-intermediary-a577a487.tiny} 的成员行 + {@code javap} 两两对齐）：
 * {@code HopperBlockEntity#isOnCustomCooldown}=`method_11242`、{@code setCooldown}=`method_11238`；
 * {@code Container#isEmpty}=`method_5442`；{@code ItemStack#getCount}=`method_7947`。
 *
 * <p><b>访问级别依赖我们捆的 Forge AT</b>：原版 jar 里 {@code method_11238}/{@code method_11242}
 * 是 {@code private}，是 Forge 的补丁把它们提成 {@code public}。我们原封不动捆着的那份
 * {@code forge-47.4.28.cfg} 里有对应的两条（{@code public … HopperBlockEntity m_59395_(I)V}、
 * {@code public … m_59409_()Z}），所以**编译面与运行期都按 public 走**；编译必须对着
 * {@code build/at-view/minecraft-1.20.1-intermediary-forge-widened.jar}，对着未加宽的原版 jar 是编不过的
 * ——那不是本类的缺陷，是 AT 面没生效。
 *
 * <p><b>没做的</b>：无。上游这个类只有一个构造器和一个重写的 {@code insertItem}，都在。
 */
public class VanillaHopperItemHandler extends InvWrapper {

    private final class_2614 hopper;

    /**
     * 包一个漏斗方块实体。
     *
     * @param hopper 非空：既作为 {@link InvWrapper} 的底层容器，也用来读写冷却状态
     */
    public VanillaHopperItemHandler(class_2614 hopper) {
        super(Objects.requireNonNull(hopper, "hopper：包装对象与冷却状态都由它提供，不能缺席"));
        this.hopper = hopper;
    }

    /**
     * 往第 {@code slot} 个槽放物品；真的放进去、且漏斗**从空变成非空**时，按原版给它设 8 tick 冷却。
     *
     * <p>模拟只算不动：{@code simulate=true} 时直接交回父类，不碰冷却——模拟不该让漏斗进入冷却。
     *
     * <p>注意「原本是不是空的」必须在写入**之前**取，写入之后再问就永远是非空了（上游同）。
     */
    @Override
    public class_1799 insertItem(int slot, class_1799 stack, boolean simulate) {
        if (simulate) {
            return super.insertItem(slot, stack, simulate);
        }
        boolean wasEmpty = getInv().method_5442();
        int originalStackSize = stack.method_7947();
        class_1799 remainder = super.insertItem(slot, stack, simulate);
        if (wasEmpty && originalStackSize > remainder.method_7947()) {
            if (!hopper.method_11242()) {
                hopper.method_11238(8);
            }
        }
        return remainder;
    }
}
