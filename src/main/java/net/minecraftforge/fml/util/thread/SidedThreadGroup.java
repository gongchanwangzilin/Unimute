package net.minecraftforge.fml.util.thread;

import net.minecraftforge.fml.LogicalSide;

/**
 * 带侧别的线程组（对标 {@code net.minecraftforge:fmlcore:1.20.1-47.4.28} 里同名类，
 * 按 {@code javap -p -c} 逐条核过）。
 *
 * <p>上游形态：{@code final class}、继承 {@link ThreadGroup}、实现 {@link java.util.concurrent.ThreadFactory}，
 * 构造器（包内）用侧别名当线程组名；{@link #newThread(Runnable)} 造出的线程挂在**这个**组下。
 * 这三条全部实现——判侧别靠的就是「当前线程的组是不是这个组」，少一层就没有判据。
 *
 * <p>{@link #getSide()} 是上游唯一的公开读法。两个实例由 {@link SidedThreadGroups} 持有，
 * 上游不开放第三个构造入口，这里也不开放。
 */
public final class SidedThreadGroup extends ThreadGroup implements java.util.concurrent.ThreadFactory {

    private final LogicalSide side;

    SidedThreadGroup(LogicalSide side) {
        super(side.name());
        this.side = side;
    }

    /** 这个线程组代表的侧别。 */
    public LogicalSide getSide() {
        return side;
    }

    /**
     * 造一个挂在本组下的线程（上游同形：{@code new Thread(this, runnable)}），但**是守护线程**。
     *
     * <p>差别只在一处、后果只在一处：上游那具线程在游戏进程里由主循环牵着，守护与否看不出区别；
     * 而我们的加载器进程在拒绝或崩溃时没有任何东西替它收尾——只要模组起过一个这种线程，
     * 进程就会挂到有人手动杀为止（实测：一个 10 小时的僵尸，吃 1.3 GB）。判侧别的语义不受影响：
     * 线程组仍然是 {@code this}，{@link #getSide()} 与 {@code EffectiveSide} 的判据都不看守护位。
     *
     * <p><b>[SHIM-DEVIATION] 这是对上游的有意偏离</b>，写在这里而不是藏在行为里：垫片语义该跟上游走的是
     * 「怎么判」，不是「进程什么时候退」。清单见 {@code handoffs/l5-shim-deviations.md}，用
     * {@code grep -rn "SHIM-DEVIATION" src/main/java} 一次找全——这条标记是给「拿上游行为对表的人」用的：
     * 没有它，偏离会被当成 bug 修回去。
     */
    @Override
    public Thread newThread(Runnable runnable) {
        Thread thread = new Thread(this, runnable);
        thread.setDaemon(true);
        return thread;
    }
}
