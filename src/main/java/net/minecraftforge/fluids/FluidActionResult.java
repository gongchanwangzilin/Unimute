package net.minecraftforge.fluids;

import net.minecraft.class_1799;

/**
 * 流体交互（往容器里灌/抽）的结果（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名类，
 * 字段、两个构造器与 {@code FAILURE} 常量按 {@code javap -p -c} 对齐）。
 *
 * <p>形状是上游的「公开 final 字段 + 访问器」两套并存：{@code success}/{@code result} 是 public final，
 * {@link #isSuccess()}/{@link #getResult()} 是访问器。两条都要留——模组两种写法都有。
 * {@code FAILURE} 在 {@code <clinit>} 里是 {@code new FluidActionResult(false, ItemStack.EMPTY)}
 * （字节码 {@code iconst_0} + {@code ItemStack.EMPTY} = {@code class_1799.field_8037}）。
 *
 * <p><b>本轮修正</b>：此前这里写成 {@code new FluidActionResult(false, null)}，注释还声称上游也是 null。
 * 字节码不是：上游给的是 {@code ItemStack.EMPTY}。差别不在「能不能跑」——{@code FAILURE.getResult()}
 * 在我们这里返回 {@code null}，模组随后一个 {@code .isEmpty()} 就是 NPE，而 {@code FAILURE} 恰恰是
 * 「这次搬运失败了」的那条分支，等于把失败路径换成崩溃路径。
 */
public class FluidActionResult {

    public static final FluidActionResult FAILURE = new FluidActionResult(false, class_1799.field_8037);

    public final boolean success;
    public final class_1799 result;

    public FluidActionResult(class_1799 result) {
        this(true, result);
    }

    private FluidActionResult(boolean success, class_1799 result) {
        this.success = success;
        this.result = result;
    }

    public boolean isSuccess() {
        return success;
    }

    public class_1799 getResult() {
        return result;
    }
}
