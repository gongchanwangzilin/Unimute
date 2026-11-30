package net.minecraftforge.fml.event.lifecycle;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.ModLoadingStage;

/**
 * 「这一阶段的工作可以并行跑」的生命周期事件（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.fml.event.lifecycle.ParallelDispatchEvent}）。
 *
 * <p>上游形状：构造器 {@code (ModContainer, ModLoadingStage)}，两个 {@code enqueueWork} 重载
 * （{@code Runnable} 与 {@code Supplier<T>}），返回 {@code CompletableFuture}。
 *
 * <p><b>与上游的差异，只有一处，且必须说清</b>：上游是把工作放进 {@code DeferredWorkQueue}、
 * 在该阶段末尾统一跑；我们还没有那台队列（阶段机没接进启动路径），所以 {@link #enqueueWork} 当场执行、
 * 返回已完成的 future。**这是真的执行，不是假成功**——模组的 setup 工作会真的发生；代价是失去
 * 「同阶段并行、阶段末尾统一完成」的时序。第一次出现时打一行 {@code parallel-dispatch inline=…}，
 * 不让这件事只写在注释里。
 *
 * <p>为什么不做成「收了但不跑」：那才是假成功——模组的初始化被丢掉，而它自己以为交上去了。
 */
public class ParallelDispatchEvent extends ModLifecycleEvent {

    private static boolean inlineReported;

    private final ModLoadingStage stage;

    public ParallelDispatchEvent(ModContainer container, ModLoadingStage stage) {
        super(container);
        this.stage = Objects.requireNonNull(stage, "stage");
    }

    /** 当场执行这段工作，返回已完成的 future（差异见类注释）。 */
    public CompletableFuture<Void> enqueueWork(Runnable work) {
        Objects.requireNonNull(work, "work");
        reportInline("Runnable");
        work.run();
        return CompletableFuture.completedFuture(null);
    }

    /** 当场执行这段工作，返回已完成的 future（差异见类注释）。 */
    public <T> CompletableFuture<T> enqueueWork(Supplier<T> work) {
        Objects.requireNonNull(work, "work");
        reportInline("Supplier");
        return CompletableFuture.completedFuture(work.get());
    }

    @Override
    String stageName() {
        return stage.name();
    }

    private static void reportInline(String kind) {
        if (!inlineReported) {
            inlineReported = true;
            System.out.println("parallel-dispatch inline=" + kind
                    + " reason=阶段机与 DeferredWorkQueue 还没接进启动路径，工作当场执行而不是收入队列"
                    + "（真执行，不是假成功；失去的是同阶段并行与「阶段末尾统一完成」的时序）");
        }
    }
}
