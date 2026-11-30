package net.minecraftforge.fluids.capability;

import net.minecraftforge.fluids.FluidStack;

/**
 * 流体容器（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.fluids.capability.IFluidHandler}）。
 *
 * <p>上游 javap 原文的七个抽象成员逐条照抄：{@code getTanks}/{@code getFluidInTank}/{@code getTankCapacity}/
 * {@code isFluidValid}/{@code fill}/{@code drain} 两个重载。create 侧引用 78 次（{@code drain}20
 * {@code getTanks}18 {@code getFluidInTank}17 {@code fill}11 {@code getTankCapacity}8 {@code isFluidValid}4），
 * 所以这一族不实现就等于 create 的整条流体链断掉。
 *
 * <p><b>语义照上游</b>：{@code fill}/{@code drain} 返回**实际接受/取出的量**，不接受时返回
 * {@link FluidStack#EMPTY}（那一份单例）——不是 null。{@code SIMULATE} 只算不动。
 */
public interface IFluidHandler {

    /** 罐数。 */
    int getTanks();

    /** 第 {@code tank} 个罐里的流体（空罐返回 {@link FluidStack#EMPTY}）。 */
    FluidStack getFluidInTank(int tank);

    /** 第 {@code tank} 个罐的容量。 */
    int getTankCapacity(int tank);

    /** 这个罐收不收这种流体。 */
    boolean isFluidValid(int tank, FluidStack stack);

    /** 注入，返回实际接受的量。 */
    int fill(FluidStack resource, FluidAction action);

    /** 按「最多这么些」抽出，返回实际抽出的那一份。 */
    FluidStack drain(FluidStack resource, FluidAction action);

    /** 按数量抽出，返回实际抽出的那一份。 */
    FluidStack drain(int maxDrain, FluidAction action);

    /**
     * 执行还是只模拟（上游同名枚举）。
     *
     * <p>它是 {@code fill}/{@code drain} 的一个形参，**不许折成布尔**：模组里有 {@code action.execute()}
     * 这种调用（create 侧 4 次），换成布尔就是签名不兼容。
     */
    enum FluidAction {
        /** 真的搬。 */
        EXECUTE(true),
        /** 只算能搬多少，状态不变。 */
        SIMULATE(false);

        private final boolean execute;

        FluidAction(boolean execute) {
            this.execute = execute;
        }

        /** 这次要真的动吗。 */
        public boolean execute() {
            return execute;
        }

        /** 这次只模拟吗（与 {@link #execute()} 互为反面，上游两个都提供）。 */
        public boolean simulate() {
            return !execute;
        }
    }
}
