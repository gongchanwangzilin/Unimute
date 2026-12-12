package org.apache.logging.log4j;

import org.apache.logging.log4j.message.Message;
import org.apache.logging.log4j.util.Supplier;

/**
 * 上游 log4j2 <b>2.19.0</b>（1.20.1 的 version json 就是这一版）的 {@code org.apache.logging.log4j.LogBuilder}
 * ——是一个 <b>interface</b>，不是类。
 *
 * <h2>这条形状不是学术问题</h2>
 *
 * <pre>
 * IncompatibleClassChangeError: class org.apache.logging.log4j.internal.DefaultLogBuilder can not implement
 *   org.apache.logging.log4j.LogBuilder, because it is not an interface
 * </pre>
 *
 * <p>真机上就是这么炸的：本仓曾把它写成 {@code public final class}，而 log4j-core 里的
 * {@code DefaultLogBuilder implements LogBuilder} 是真的，两者相遇时 JVM 直接 ICCE——
 * **报错句式会把人往「模组写错了」带**，而事实是我们把接口做成了类。
 *
 * <p>同理，{@link Logger} 也是 interface（那一侧我们已经写对了）。判据不靠记性：
 * {@code LogBuilderKindTest} 逐个读类文件的 {@code ACC_INTERFACE} 位与上游对齐。
 *
 * <h2>成员面</h2>
 *
 * <p>按上游 2.19.0 的 {@code javap -p} 原样声明：{@code withMarker}/{@code withThrowable}/{@code withLocation}
 * 三组成员 + 全部 {@code log(...)} 重载（含 {@code CharSequence}、{@code Object}、变参与 1..10 个固定参数、
 * {@code util.Supplier}、{@code message.Message}、无参）+ 静态 {@link #NOOP}。
 *
 * <p>实现方是 {@code dev.unimute.host.logging.LevelLogBuilder}（我们自己的日志写出点）；上游 log4j-core 的
 * {@code DefaultLogBuilder} 若在场，它就是另一份实现——**两份实现共存是合法的**，那正是接口的意义。
 */
public interface LogBuilder {

    /**
     * 一个什么都不写的 builder（上游语义：只为让调用点不必判空）。
     *
     * <p>丢掉日志在这里是**上游自己规定的**行为，不是我们的静默降级。
     */
    LogBuilder NOOP = new NoopLogBuilder();

    LogBuilder withMarker(Marker marker);

    LogBuilder withThrowable(Throwable throwable);

    LogBuilder withLocation();

    LogBuilder withLocation(StackTraceElement location);

    void log(CharSequence message);

    void log(String message);

    void log(String message, Object... params);

    void log(String message, Supplier<?>... params);

    void log(String message, Object p0);

    void log(String message, Object p0, Object p1);

    void log(String message, Object p0, Object p1, Object p2);

    void log(String message, Object p0, Object p1, Object p2, Object p3);

    void log(String message, Object p0, Object p1, Object p2, Object p3, Object p4);

    void log(String message, Object p0, Object p1, Object p2, Object p3, Object p4, Object p5);

    void log(String message, Object p0, Object p1, Object p2, Object p3, Object p4, Object p5, Object p6);

    void log(String message, Object p0, Object p1, Object p2, Object p3, Object p4, Object p5, Object p6, Object p7);

    void log(
            String message,
            Object p0,
            Object p1,
            Object p2,
            Object p3,
            Object p4,
            Object p5,
            Object p6,
            Object p7,
            Object p8);

    void log(
            String message,
            Object p0,
            Object p1,
            Object p2,
            Object p3,
            Object p4,
            Object p5,
            Object p6,
            Object p7,
            Object p8,
            Object p9);

    void log(Object message);

    void log(Supplier<?> messageSupplier);

    void log(Message message);

    void log();

    /** 上游 {@link #NOOP} 的实现：每个方法都不产生记录，{@code withXxx} 返回自己。 */
    final class NoopLogBuilder implements LogBuilder {

        @Override
        public LogBuilder withMarker(Marker marker) {
            return this;
        }

        @Override
        public LogBuilder withThrowable(Throwable throwable) {
            return this;
        }

        @Override
        public LogBuilder withLocation() {
            return this;
        }

        @Override
        public LogBuilder withLocation(StackTraceElement location) {
            return this;
        }

        @Override
        public void log(CharSequence message) {}

        @Override
        public void log(String message) {}

        @Override
        public void log(String message, Object... params) {}

        @Override
        public void log(String message, Supplier<?>... params) {}

        @Override
        public void log(String message, Object p0) {}

        @Override
        public void log(String message, Object p0, Object p1) {}

        @Override
        public void log(String message, Object p0, Object p1, Object p2) {}

        @Override
        public void log(String message, Object p0, Object p1, Object p2, Object p3) {}

        @Override
        public void log(String message, Object p0, Object p1, Object p2, Object p3, Object p4) {}

        @Override
        public void log(String message, Object p0, Object p1, Object p2, Object p3, Object p4, Object p5) {}

        @Override
        public void log(String message, Object p0, Object p1, Object p2, Object p3, Object p4, Object p5, Object p6) {}

        @Override
        public void log(
                String message, Object p0, Object p1, Object p2, Object p3, Object p4, Object p5, Object p6, Object p7) {}

        @Override
        public void log(
                String message,
                Object p0,
                Object p1,
                Object p2,
                Object p3,
                Object p4,
                Object p5,
                Object p6,
                Object p7,
                Object p8) {}

        @Override
        public void log(
                String message,
                Object p0,
                Object p1,
                Object p2,
                Object p3,
                Object p4,
                Object p5,
                Object p6,
                Object p7,
                Object p8,
                Object p9) {}

        @Override
        public void log(Object message) {}

        @Override
        public void log(Supplier<?> messageSupplier) {}

        @Override
        public void log(Message message) {}

        @Override
        public void log() {}
    }
}
