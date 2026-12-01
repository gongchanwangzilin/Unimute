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

    /** 造一个挂在本组下的线程（上游同形：{@code new Thread(this, runnable)}）。 */
    @Override
    public Thread newThread(Runnable runnable) {
        return new Thread(this, runnable);
    }
}
