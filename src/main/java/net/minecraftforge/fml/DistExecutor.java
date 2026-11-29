package net.minecraftforge.fml;

import java.util.concurrent.Callable;
import java.util.function.Supplier;
import net.minecraftforge.api.distmarker.Dist;

/**
 * 按侧别执行代码（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.fml.DistExecutor}，
 * 逐条按 {@code fmlcore-1.20.1-47.4.28.jar} 的 {@code javap -p} 原文对齐）。
 *
 * <p>上游公开面（原样抄下来）：
 * <pre>
 * public static &lt;T&gt; T callWhenOn(Dist, Supplier&lt;Callable&lt;T&gt;&gt;);
 * public static &lt;T&gt; T unsafeCallWhenOn(Dist, Supplier&lt;Callable&lt;T&gt;&gt;);
 * public static &lt;T&gt; T safeCallWhenOn(Dist, Supplier&lt;DistExecutor$SafeCallable&lt;T&gt;&gt;);
 * public static void runWhenOn(Dist, Supplier&lt;Runnable&gt;);
 * public static void unsafeRunWhenOn(Dist, Supplier&lt;Runnable&gt;);
 * public static void safeRunWhenOn(Dist, Supplier&lt;DistExecutor$SafeRunnable&gt;);
 * public static &lt;T&gt; T runForDist(Supplier&lt;Supplier&lt;T&gt;&gt;, Supplier&lt;Supplier&lt;T&gt;&gt;);
 * public static &lt;T&gt; T unsafeRunForDist(Supplier&lt;Supplier&lt;T&gt;&gt;, Supplier&lt;Supplier&lt;T&gt;&gt;);
 * public static &lt;T&gt; T safeRunForDist(Supplier&lt;DistExecutor$SafeSupplier&lt;T&gt;&gt;, Supplier&lt;DistExecutor$SafeSupplier&lt;T&gt;&gt;);
 * </pre>
 *
 * <p>上一版我们把它写成 {@code Supplier<Runnable>} 的三种变体，与上游<b>描述符不同</b>：
 * {@code runForDist} 上游是第一/第二个参数分别给客户端与服务端，而且返回 {@code Object}。
 * 这类「名字对、签名错」在链接期同样是 {@code NoSuchMethodError}，所以以 javap 原文为准。
 *
 * <p><b>我们的实现</b>：我们是客户端加载器，当前侧别恒为 {@link Dist#CLIENT}，所以 CLIENT 分支
 * <b>真的执行</b>、另一支不执行（不是返回 null 假装做了）。{@code safe*} 与 {@code unsafe*} 的差别在上游是
 * 「参数里的类型是否延后解析」，我们两边都靠 {@code Supplier} 延后取用，因此行为一致；
 * 这一点写在每个方法上，不让读者去猜。
 */
public final class DistExecutor {

    /** 当前侧别：我们是客户端加载器。 */
    private static final Dist CURRENT = Dist.CLIENT;

    private DistExecutor() {}

    /** 当前侧别（供体内诊断与测试读，不是上游 API）。 */
    public static Dist current() {
        return CURRENT;
    }

    /** 上游：当前侧别等于 {@code dist} 就取用并返回；否则返回 {@code null}（上游同样返回 null）。 */
    public static <T> T callWhenOn(Dist dist, Supplier<Callable<T>> toRun) {
        return call(dist, toRun);
    }

    /** 上游：同 {@link #callWhenOn}；差别只是参数类型在装载期就解析。 */
    public static <T> T unsafeCallWhenOn(Dist dist, Supplier<Callable<T>> toRun) {
        return call(dist, toRun);
    }

    /** 上游：同 {@link #callWhenOn}，参数类型延后解析。 */
    public static <T> T safeCallWhenOn(Dist dist, Supplier<SafeCallable<T>> toRun) {
        if (CURRENT != dist) {
            return null;
        }
        SafeCallable<T> callable = require(toRun, dist);
        try {
            return callable.call();
        } catch (Exception failed) {
            throw new IllegalStateException("DistExecutor.safeCallWhenOn 的调用体抛出（侧别 " + dist + "）: " + failed, failed);
        }
    }

    /** 上游：当前侧别等于 {@code dist} 就执行。 */
    public static void runWhenOn(Dist dist, Supplier<Runnable> toRun) {
        run(dist, toRun);
    }

    /** 上游：同 {@link #runWhenOn}。 */
    public static void unsafeRunWhenOn(Dist dist, Supplier<Runnable> toRun) {
        run(dist, toRun);
    }

    /** 上游：同 {@link #runWhenOn}，参数类型延后解析。 */
    public static void safeRunWhenOn(Dist dist, Supplier<SafeRunnable> toRun) {
        if (CURRENT != dist) {
            return;
        }
        SafeRunnable runnable = require(toRun, dist);
        runnable.run();
    }

    /**
     * 上游：第一个参数是客户端分支、第二个是服务端分支，按当前侧别取用其中一个的返回值。
     *
     * <p>我们是客户端：{@code client} 分支真的执行，{@code server} 分支不执行。
     */
    public static <T> T runForDist(Supplier<Supplier<T>> client, Supplier<Supplier<T>> server) {
        return pick(client, server).get();
    }

    /** 上游：同 {@link #runForDist}。 */
    public static <T> T unsafeRunForDist(Supplier<Supplier<T>> client, Supplier<Supplier<T>> server) {
        return runForDist(client, server);
    }

    /** 上游：同 {@link #runForDist}，参数类型延后解析。 */
    public static <T> T safeRunForDist(Supplier<SafeSupplier<T>> client, Supplier<SafeSupplier<T>> server) {
        Supplier<SafeSupplier<T>> chosen = CURRENT == Dist.CLIENT ? client : server;
        return require(chosen, CURRENT).get();
    }

    private static <T> T call(Dist dist, Supplier<Callable<T>> toRun) {
        if (CURRENT != dist) {
            return null;
        }
        Callable<T> callable = require(toRun, dist);
        try {
            return callable.call();
        } catch (Exception failed) {
            throw new IllegalStateException("DistExecutor.callWhenOn 的调用体抛出（侧别 " + dist + "）: " + failed, failed);
        }
    }

    private static void run(Dist dist, Supplier<Runnable> toRun) {
        if (CURRENT != dist) {
            return;
        }
        Runnable runnable = require(toRun, dist);
        runnable.run();
    }

    private static <T> Supplier<T> pick(Supplier<Supplier<T>> client, Supplier<Supplier<T>> server) {
        return CURRENT == Dist.CLIENT ? require(client, CURRENT) : require(server, CURRENT);
    }

    private static <T> T require(Supplier<T> supplier, Dist dist) {
        if (supplier == null) {
            throw new IllegalArgumentException("DistExecutor 的参数不能为 null（侧别 " + dist + "，上游同样不接受）");
        }
        T value = supplier.get();
        if (value == null) {
            throw new IllegalStateException("DistExecutor 的 Supplier 返回了 null（侧别 " + dist
                    + "）：上游在这里会直接 NPE，我们给一条能读懂的话");
        }
        return value;
    }

    /** 上游的标记接口：{@code safe*} 系列用它证明「这些类型只在真正执行时才解析」。 */
    public interface SafeReferent {}

    /** 上游的「安全可运行体」。 */
    public interface SafeRunnable extends SafeReferent, Runnable {}

    /** 上游的「安全可调用体」。 */
    public interface SafeCallable<T> extends SafeReferent, Callable<T> {}

    /** 上游的「安全供应者」。 */
    public interface SafeSupplier<T> extends SafeReferent, Supplier<T> {}
}
