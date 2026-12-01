package net.minecraftforge.fml.util.thread;

import net.minecraftforge.fml.LogicalSide;

/**
 * 「当前代码实际在哪一侧执行」的判据（对标 {@code net.minecraftforge:fmlcore:1.20.1-47.4.28}
 * 里同名类，方法与字节码一字不差）。
 *
 * <p>上游实现只有一条判据：看**当前线程所在的线程组**是不是 {@link SidedThreadGroup}——
 * 是就取它声明的侧别，不是就答 {@link LogicalSide#CLIENT}。上游没有第二条线索
 * （不看线程名、不看栈、不看 TCCL），所以这里也不加第二条：多一条猜测判据等于给「判错」开路，
 * 而判错的后果是模组在服务端线程上执行客户端逻辑（不崩、结果错）。
 *
 * <p><b>已知缺口（归 {@code host/**}，不在这里补）</b>：宿主目前没有把游戏线程放进
 * {@link SidedThreadGroups#CLIENT}/{@link SidedThreadGroups#SERVER}，所以今天所有线程都答 {@code CLIENT}。
 * 集成服务端（单人游戏里那条 {@code Server thread}）之前，服务端线程上的取值是错的。
 */
public class EffectiveSide {

    public EffectiveSide() {}

    /** 当前线程的侧别：线程组是 {@link SidedThreadGroup} 就取它的，否则 {@code CLIENT}（上游同形）。 */
    public static LogicalSide get() {
        ThreadGroup group = Thread.currentThread().getThreadGroup();
        return group instanceof SidedThreadGroup sided ? sided.getSide() : LogicalSide.CLIENT;
    }
}
