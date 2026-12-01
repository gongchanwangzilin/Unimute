package net.minecraftforge.fml;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 某加载阶段里「先收下、阶段末尾统一跑」的工作队列（对标 {@code net.minecraftforge:fmlcore:1.20.1-47.4.28}
 * 里同名类；{@code enqueueWork} 的「执行器只把任务存起来」这一手按 {@code javap -p -c} 原样实现）。
 *
 * <p>上游的机制值得照抄而不是简化：{@code enqueueWork} 里 {@code future = CompletableFuture.runAsync(work, executor)}
 * 而 {@code executor} 只是 {@code r -> task.runnable = r}——**任务不入线程池，只把可执行体存进 {@link TaskInfo}**，
 * 等 {@link #runTasks()} 在同一线程里按入队顺序跑完，future 才完成。直接改用线程池会让「阶段末尾统一完成」
 * 这个保证消失，模组会在依赖该顺序的地方看到还没跑完的数据。
 *
 * upstream: FML 1.20.1-47.4.28 {@code net.minecraftforge.fml.DeferredWorkQueue}（{@code makeRunnable} 的
 * {@code catch (Throwable t)} 上游就是不外抛：异常交给 {@code captureException} 拆掉 {@code CompletionException}
 * 外壳后塞进共享 {@code RuntimeException} 的 suppressed，由 {@link #runTasks()} 在全部任务跑完后一次性抛出。
 * 上游那一处还打一条 fatal 日志，我们没有 log4j 所以那行没有；抛的形态与收集点一致）。
 *
 * <p>异常语义也照抄：任务抛的异常由 {@code CompletableFuture} 自己收进**它那条 future**
 * （{@code join()} 得到 {@code CompletionException}），这也是模组能看出「我这段工作失败了」的唯一途径。
 * 共享的 {@code RuntimeException} 只在「可执行体本身在 future 之外抛」时才收得到，收满了 {@link #runTasks()}
 * 会在全部任务跑完后把它抛出去（上游同一处还打 fatal 日志；我们没有 log4j，日志那行没有，抛的形态一致）。
 *
 * <p><b>已实现</b>：构造器（顺带把自己登记进 {@code workQueues}，上游同形）、{@link #lookup}、
 * {@link #runTasks()}、两个 {@code enqueueWork} 重载、{@link TaskInfo}。
 *
 * <p><b>今天谁在用它</b>：我们的 {@code ParallelDispatchEvent.enqueueWork} 目前是**当场执行**（没有阶段机把它
 * 收进队列），所以这张队列只被「直接调 {@link #lookup} 的模组」用到。宿主接上阶段机之后，
 * {@code ParallelDispatchEvent} 应当改成往这里投递，那时 {@link #runTasks()} 才有调用方。
 * 这条差异在 {@code ParallelDispatchEvent} 的 javadoc 里也写着，两处不许各说一套。
 */
public class DeferredWorkQueue {

    private static final Map<ModLoadingStage, DeferredWorkQueue> workQueues = new HashMap<>();

    private final ConcurrentLinkedDeque<TaskInfo> tasks = new ConcurrentLinkedDeque<>();
    private final ModLoadingStage modLoadingStage;

    /** 建一个属于某阶段的队列并登记（上游构造器就做这件事）。 */
    public DeferredWorkQueue(ModLoadingStage stage) {
        this.modLoadingStage = stage;
        workQueues.put(stage, this);
    }

    /** 取某阶段的队列；阶段没有队列时给空 {@link Optional}（上游同形）。 */
    public static Optional<DeferredWorkQueue> lookup(Optional<ModLoadingStage> stage) {
        return Optional.ofNullable(workQueues.get(stage.orElse(null)));
    }

    /**
     * 把这一阶段收下的工作按入队顺序跑完；有任务抛异常时最后把收集异常的那个 {@link RuntimeException} 抛出去。
     */
    public void runTasks() {
        if (tasks.isEmpty()) {
            return;
        }
        RuntimeException errors = new RuntimeException("Errors during deferred work for stage " + modLoadingStage);
        tasks.forEach(task -> makeRunnable(task, Runnable::run, errors));
        if (errors.getSuppressed().length > 0) {
            throw errors;
        }
    }

    /** 收下一段工作；返回的 future 在 {@link #runTasks()} 跑到它时完成。 */
    public CompletableFuture<Void> enqueueWork(ModContainer owner, Runnable work) {
        return enqueueWork(owner, task -> CompletableFuture.runAsync(work, parked(task)));
    }

    /** 收下一个带返回值的工作；返回的 future 在 {@link #runTasks()} 跑到它时完成并带值。 */
    public <T> CompletableFuture<T> enqueueWork(ModContainer owner, Supplier<T> work) {
        return enqueueWork(owner, task -> CompletableFuture.supplyAsync(work, parked(task)));
    }

    /**
     * 上游同形的私有入口：先让 lambda 把可执行体挂进 {@link TaskInfo}，再把任务入队。
     */
    private <T> CompletableFuture<T> enqueueWork(ModContainer owner, Function<TaskInfo, CompletableFuture<T>> work) {
        TaskInfo task = new TaskInfo(owner);
        CompletableFuture<T> future = work.apply(task);
        task.future = future;
        tasks.add(task);
        return future;
    }

    /**
     * 「执行器」：不执行，只把可执行体存进任务里。上游就是用这个把 {@code runAsync} 的即时执行变成延迟执行。
     */
    private static Executor parked(TaskInfo task) {
        return runnable -> task.parked = runnable;
    }

    private static void makeRunnable(TaskInfo task, Executor executor, RuntimeException errors) {
        executor.execute(() -> {
            try {
                task.parked.run();
            } catch (Throwable t) {
                captureException(task.owner.getModId(), errors, t);
            }
        });
    }

    /** 上游同形的异常收集：拆掉 {@code CompletionException} 外壳，加进 suppressed，返回 {@code null}。 */
    private static <T> T captureException(String modId, RuntimeException errors, Throwable throwable) {
        Throwable cause = throwable instanceof CompletionException && throwable.getCause() != null
                ? throwable.getCause()
                : throwable;
        errors.addSuppressed(cause);
        return null;
    }

    /** 一条排队中的任务（上游嵌套类：owner、可执行体、future，全部私有）。 */
    static final class TaskInfo {

        private final ModContainer owner;
        private Runnable parked;
        private CompletableFuture<?> future;

        private TaskInfo(ModContainer owner) {
            this.owner = owner;
        }
    }
}
