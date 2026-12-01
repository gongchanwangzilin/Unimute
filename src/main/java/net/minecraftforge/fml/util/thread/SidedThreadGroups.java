package net.minecraftforge.fml.util.thread;

import net.minecraftforge.fml.LogicalSide;

/**
 * 两个侧别各一个线程组（对标 {@code net.minecraftforge:fmlcore:1.20.1-47.4.28} 里同名类，
 * 按 {@code javap -p -c} 的 {@code static {}} 对齐：{@code CLIENT = new SidedThreadGroup(CLIENT)}、
 * {@code SERVER = new SidedThreadGroup(SERVER)}，顺序一致）。
 *
 * <p>这两个实例是 {@link EffectiveSide#get()} 的唯一判据：宿主把服务端主线程放进
 * {@link #SERVER} 组，那个线程里的 {@code EffectiveSide.get()} 才会答 {@code SERVER}。
 * <b>当前宿主还没有把任何线程放进这两个组</b>（那在 {@code host/**}，不归本文件）——所以今天
 * {@code EffectiveSide.get()} 在所有线程上都答 {@code CLIENT}，这是已知缺口，不在这里用
 * 「线程名里有没有 Server」这类猜测去补：猜错就是静默错。
 */
public final class SidedThreadGroups {

    /** 客户端侧线程组。 */
    public static final SidedThreadGroup CLIENT = new SidedThreadGroup(LogicalSide.CLIENT);

    /** 服务端侧线程组。 */
    public static final SidedThreadGroup SERVER = new SidedThreadGroup(LogicalSide.SERVER);

    private SidedThreadGroups() {}
}
