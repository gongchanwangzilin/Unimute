package net.minecraftforge.fml;

import java.util.function.Supplier;
import net.minecraftforge.api.distmarker.Dist;

/**
 * 按侧别执行代码（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.fml.DistExecutor}）。
 *
 * <p><b>上游语义（47.4.x）</b>：模组把「客户端才能碰的代码」包进 {@code safeRunWhenOn(Dist.CLIENT, () -> ...)}
 * 这类调用，好让同一份 jar 在两种侧别上都能装载。四个入口的分工：
 * <ul>
 *   <li>{@code unsafeRunWhenOn(dist, Supplier)}：当前侧别等于 {@code dist} 就执行，否则什么都不做；
 *       "unsafe" 指的是参数类型在装载期就会被解析（服务端引用客户端类会在这里崩）。</li>
 *   <li>{@code safeRunWhenOn(dist, Supplier)}：同上，但参数类型延后到真要执行时才解析，
 *       所以服务端 jar 里带着客户端类也不会在装载期炸——这是模组最常用的那个。</li>
 *   <li>{@code unsafeRunForDist(DistExecutor, Supplier)} / {@code safeRunForDist(...)}：按一个
 *       「取当前侧别」的函数挑分支，取到的侧别决定跑哪一支。</li>
 * </ul>
 *
 * <p><b>我们的实现</b>：我们是客户端加载器，当前侧别恒为 {@link Dist#CLIENT}，
 * 所以 CLIENT 分支<b>真的执行</b>、另一支不执行（不是返回 null 假装做了）。
 * {@code safeRunForDist} 的 «延后解析» 我们按同一效果实现：分支内容由 {@code Supplier} 提供，
 * 只有真被选中时才 {@code get()}——这已经是上游的效果，不需要额外的类型延后机制。
 *
 * <p><b>已知边界</b>：我们不做专用服务端，所以 {@link Dist#DEDICATED_SERVER} 分支在本加载器里
 * 永远不会被执行；这不是未实现，是这里没有那个侧别。
 */
public final class DistExecutor {

    /** 当前侧别：我们是客户端加载器。 */
    private static final Dist CURRENT = Dist.CLIENT;

    private DistExecutor() {}

    /** 当前侧别（供体内诊断与测试读，不是上游 API）。 */
    public static Dist current() {
        return CURRENT;
    }

    private static void runOn(Dist dist, Supplier<Runnable> toRun) {
        if (CURRENT != dist) {
            return;
        }
        Supplier<Runnable> action = toRun;
        if (action == null) {
            throw new IllegalArgumentException("DistExecutor 的动作不能为 null（上游同样不接受）: " + dist);
        }
        Runnable runnable = action.get();
        if (runnable == null) {
            throw new IllegalStateException("DistExecutor 的 Supplier 返回了 null，侧别 " + dist
                    + "：上游在这里会直接 NPE，我们给一条能读懂的话");
        }
        runnable.run();
    }

    /** 上游同名方法：当前侧别等于 {@code dist} 就执行。 */
    public static void unsafeRunWhenOn(Dist dist, Supplier<Runnable> toRun) {
        runOn(dist, toRun);
    }

    /** 上游同名方法：语义与 {@link #unsafeRunWhenOn} 相同，类型解析延后是上游的字节码层面的差异。 */
    public static void safeRunWhenOn(Dist dist, Supplier<Runnable> toRun) {
        runOn(dist, toRun);
    }

    /** 按「取当前侧别」的函数挑分支，未选中的那一支不执行。 */
    public static void unsafeRunForDist(java.util.function.Supplier<Dist> side, Supplier<Runnable> client,
            Supplier<Runnable> server) {
        Dist current = requireSide(side).get();
        runOn(current, current == Dist.CLIENT ? client : server);
    }

    /** 与 {@link #unsafeRunForDist} 同义；上游用它表达「分支内容的类型延后解析」。 */
    public static void safeRunForDist(java.util.function.Supplier<Dist> side, Supplier<Runnable> client,
            Supplier<Runnable> server) {
        unsafeRunForDist(side, client, server);
    }

    private static java.util.function.Supplier<Dist> requireSide(java.util.function.Supplier<Dist> side) {
        if (side == null) {
            throw new IllegalArgumentException("DistExecutor 的侧别来源不能为 null（上游同样不接受）");
        }
        return side;
    }
}
