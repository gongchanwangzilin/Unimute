package net.minecraftforge.fluids;

import net.minecraft.class_1799;

/**
 * 流体交互（往容器里灌/抽）的结果（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名类，
 * 字段、两个构造器与 {@code FAILURE} 常量按 {@code javap -p -c} 对齐）。
 *
 * <p>形状是上游的「公开 final 字段 + 访问器」两套并存：{@code success}/{@code result} 是 public final，
 * {@link #isSuccess()}/{@link #getResult()} 是访问器。两条都要留——模组两种写法都有。
 * {@code FAILURE} 是 {@code (false, null)}，它的 {@code result} 就是 {@code null}，
 * 调用方必须先判 {@code isSuccess()} 再用 {@code getResult()}（上游就是这么设计的）。
 */
public class FluidActionResult {

    public static final FluidActionResult FAILURE = new FluidActionResult(false, null);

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
