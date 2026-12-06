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
 * <p><b>与上游的差异，只有一处，且必须说清</b>：上游把工作放进 {@code DeferredWorkQueue}，
 * 由该阶段的并行分发线程池跑、阶段末尾统一 {@code join}；我们还没有那台队列，
 * 所以 {@link #enqueueWork} <b>在调用方线程同步执行</b>，返回<b>已完成</b>的 future。
 *
 * <p><b>为什么这是可以接受的一档（主导者 2026-12-06 裁定）</b>：{@code enqueueWork} 的语义是
 * 「这段初始化稍后跑」，同步跑对模组是<b>正确结果</b>，差异只体现在 {@code Thread.currentThread()}
 * 与完成时刻上；抛 {@code SHIM_MEMBER_UNIMPLEMENTED} 会让本来能用的模组直接挂掉，而结果本身是对的。
 * 这与「不确定时默认拒绝」不冲突——拒绝是为了防「跑了但结果错」。
 *
 * <p><b>响亮的三条，缺一不可</b>（不是静默降级）：
 * <ol>
 *   <li><b>每次调用</b>打一行台账事件，含码 {@code PARALLEL_DISPATCH_INLINE}、任务类名与线程名
 *       （不合并成「只打第一次」：合并了就分不清到底有几个任务、各自跑在哪个线程上）；</li>
 *   <li>该事件要进启动摘要的「本次加载我们放弃了什么」一节——<b>这一条尚未接通</b>：
 *       摘要由 L1 的 {@code LoadReport#abandonedLines()} 产出，本栏不能改 {@code failure/**}；
 *       当前已按约定向主导者提出所需的一行入口（见线程报告），在接通之前本条只有 stdout 那一行；</li>
 *   <li>本段 javadoc：上游用并行分发线程池，我们在调用方线程同步执行——任务一定会跑，但不是并行。</li>
 * </ol>
 */
public class ParallelDispatchEvent extends ModLifecycleEvent {

    private final ModLoadingStage stage;

    public ParallelDispatchEvent(ModContainer container, ModLoadingStage stage) {
        super(container);
        this.stage = Objects.requireNonNull(stage, "stage");
    }

    /** 当场执行这段工作，返回已完成的 future（差异见类注释）。 */
    public CompletableFuture<Void> enqueueWork(Runnable work) {
        Objects.requireNonNull(work, "work");
        reportInline(work);
        work.run();
        return CompletableFuture.completedFuture(null);
    }

    /** 当场执行这段工作，返回已完成的 future（差异见类注释）。 */
    public <T> CompletableFuture<T> enqueueWork(Supplier<T> work) {
        Objects.requireNonNull(work, "work");
        reportInline(work);
        return CompletableFuture.completedFuture(work.get());
    }

    @Override
    String stageName() {
        return stage.name();
    }

    /**
     * 每调用一次记一行：码 + 任务类名 + 线程名。
     *
     * <p>不合并成「只记第一次」：合并之后读者无法回答「到底有几个任务、各自跑在哪个线程」，
     * 而这正是这条差异唯一可观测的证据。行数上界是「每个模组的 setup 里 enqueue 的次数」（个位到十几），
     * 不是每帧，冲不垮日志。
     */
    private static void reportInline(Object work) {
        System.out.println("PARALLEL_DISPATCH_INLINE work=" + work.getClass().getName()
                + " thread=" + Thread.currentThread().getName()
                + " reason=上游用并行分发线程池在阶段末尾统一跑；我们在调用方线程同步执行并返回已完成的 future"
                + "（任务一定会跑，差异只在执行线程与完成时刻）");
    }
}
