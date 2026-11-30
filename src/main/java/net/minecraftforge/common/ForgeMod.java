package net.minecraftforge.common;

/**
 * Forge 自己的那个「模组」（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.ForgeMod}）。
 *
 * <p>上游它是个大杂烩：一堆 {@code RegistryObject} 常量（泳速、名牌距离、牛奶流体…）与
 * {@code getInstance()}。模组对它的引用面很窄——真机（Create 6.0.8）只有
 * {@code ForgeMod.enableMilkFluid()} 这一条静态调用。
 *
 * <p><b>已实现</b>：{@link #enableMilkFluid()}。上游语义是「把牛奶注册成一个流体」——那需要
 * 原版注册表、{@code FluidType} 与桶物品三条链同时到位，我们还没有（{@code FluidType} 族都没做）。
 * 所以这里**不编造一个流体**，而是记一条能力缺口：调用方拿到的是正常返回（上游也是 void），
 * 但日志里有一行说清「这件事我们没做」，台账与启动摘要读的是同一行。
 *
 * <p><b>未实现</b>：上游的 {@code RegistryObject} 常量与 {@code getInstance()} 一个都不在此声明——
 * 它们牵出 {@code Attribute}/{@code FluidType}/{@code Codec} 一大片类型，按项目口径，「没核过的名字不许写进垫片」，
 * 调它们会得到 {@code NoSuchFieldError} / {@code NoSuchMethodError}（明确），而不是一个编造的注册项。
 */
public final class ForgeMod {

    /** 能力缺口码：牛奶流体这一族我们还没承载。 */
    static final String MILK_FLUID_GAP = "FORGE_MILK_FLUID_UNSUPPORTED";

    private static boolean milkFluidReported;

    private ForgeMod() {}

    /**
     * 上游：把牛奶流体注册进 {@code ForgeRegistries.FLUID_TYPES} 与流体注册表，并让桶能装它。
     *
     * <p>我们没有这一族（{@code FluidType}、{@code ForgeFlowingFluid} 都没做），所以不做假动作：
     * 记一条带码的缺口行，返回与上游一致的 {@code void}。模组不会因此崩溃，但玩家与世界也不会凭空多出牛奶。
     */
    public static void enableMilkFluid() {
        if (!milkFluidReported) {
            milkFluidReported = true;
            System.out.println("GAP " + MILK_FLUID_GAP
                    + " mod=create decl=ForgeMod.enableMilkFluid()"
                    + " —— 牛奶流体要 FluidType/ForgeFlowingFluid 与桶物品三条链同时到位，"
                    + "这一族我们还没实现，本次调用没有产生任何注册项");
        }
    }
}
