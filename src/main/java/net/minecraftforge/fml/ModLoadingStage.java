package net.minecraftforge.fml;

/**
 * 模组加载阶段（对标 Forge 47.4.28 {@code net.minecraftforge.fml.ModLoadingStage}）。
 *
 * <p>上游 javap 原文是 {@code public final class ModLoadingStage extends java.lang.Enum}，九个常量顺序为
 * {@code ERROR, VALIDATE, CONSTRUCT, COMMON_SETUP, SIDED_SETUP, ENQUEUE_IMC, PROCESS_IMC, COMPLETE, DONE}。
 * 常量顺序在这里照抄：上游用它排阶段先后（{@code compareTo}），顺序错了会让「已经过到哪一阶段」判错。
 *
 * <p><b>已实现</b>：九个常量本身；{@link #getDeferredWorkQueue()} 与它背后的队列（上游在枚举构造器里
 * 每个阶段建一个 {@link DeferredWorkQueue}，字节码 {@code new DeferredWorkQueue(this); putfield deferredWorkQueue}）。
 * 模组拿它是为了把工作挂到当前阶段的末尾统一跑（real: xaerominimap）。
 *
 * <p><b>未实现</b>：{@code currentState(Throwable)}——那要把整条阶段机（每个阶段一个
 * {@code IModStateTransition}）接进来；我们的阶段机还没接，声明了只能返回一个假阶段。
 */
public enum ModLoadingStage {
    ERROR,
    VALIDATE,
    CONSTRUCT,
    COMMON_SETUP,
    SIDED_SETUP,
    ENQUEUE_IMC,
    PROCESS_IMC,
    COMPLETE,
    DONE;

    private final DeferredWorkQueue deferredWorkQueue;

    ModLoadingStage() {
        this.deferredWorkQueue = new DeferredWorkQueue(this);
    }

    /**
     * 本阶段的延迟工作队列（上游 {@code javap -p -s}: {@code ()Lnet/minecraftforge/fml/DeferredWorkQueue;}）。
     *
     * <p>每个阶段一个实例，且随枚举常量一起建好：模组在入口点里拿到当前阶段的队列往里投递，
     * 阶段末尾由 {@code DeferredWorkQueue#runTasks()} 按入队顺序跑完。
     */
    public DeferredWorkQueue getDeferredWorkQueue() {
        return deferredWorkQueue;
    }
}
