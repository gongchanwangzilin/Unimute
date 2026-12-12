package dev.unimute.host.logging;

import java.util.Arrays;
import java.util.Objects;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogBuilder;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.Marker;
import org.apache.logging.log4j.message.Message;
import org.apache.logging.log4j.util.Supplier;

/**
 * 我们自己那条链上的 {@code LogBuilder} 实现：级别在构造时定下，{@code log(...)} 立刻产出一条记录。
 *
 * <p><b>与上游的关系</b>：{@code org.apache.logging.log4j.LogBuilder} 是<b>接口</b>（上游 2.19.0 如此），
 * 上游 log4j-core 的 {@code DefaultLogBuilder} 是它的另一份实现。两份实现共存正是接口的意义；曾经我们把接口
 * 写成类，于是 {@code DefaultLogBuilder implements LogBuilder} 在链接期直接
 * {@code IncompatibleClassChangeError}——而那句报错读起来像模组的问题。
 *
 * <p><b>{@code withThrowable} 怎么落地</b>：上游把它挂在 LogEvent 上，与参数互不占位。我们这条链只有一个
 * 写出入口 {@link Logger#log(Level, String, Object...)}，它的约定与上游一致——<b>末尾那个实参是异常就当异常</b>
 * （{@code LogManager.JulLogger} 里 {@code trailingThrowable} 就是这条约定）。所以这里把挂上的异常追加成
 * 最后一个实参，而不是丢掉消息模板、或者把异常塞进某个 {@code {}} 槽里。
 *
 * <p><b>答不了的一律抛</b>：{@link #withMarker(Marker)} 与两个 {@code withLocation} 没有实现——我们没有 marker
 * 体系、也不产出调用点定位；返回 {@code this} 会让调用方以为 mark/定位已经挂上了，那是把一条带信息的日志静默
 * 写成不带信息的。
 */
public final class LevelLogBuilder implements LogBuilder {

    private static final Object[] NO_PARAMS = new Object[0];

    private final Logger logger;
    private final Level level;
    private final Throwable pendingThrowable;

    /**
     * @param logger 真正的写出方
     * @param level  本次要写的级别
     */
    public LevelLogBuilder(Logger logger, Level level) {
        this(logger, level, null);
    }

    private LevelLogBuilder(Logger logger, Level level, Throwable pendingThrowable) {
        this.logger = Objects.requireNonNull(logger, "logger");
        this.level = Objects.requireNonNull(level, "level");
        this.pendingThrowable = pendingThrowable;
    }

    /** 写出方。 */
    public Logger getLogger() {
        return logger;
    }

    /** 本次要写的级别。 */
    public Level getLevel() {
        return level;
    }

    @Override
    public LogBuilder withMarker(Marker marker) {
        throw new UnsupportedOperationException(
                "LogBuilder#withMarker: 本宿主没有 marker 体系，挂不上它；返回 this 会把一条带 mark 的日志静默写成"
                        + "不带 mark 的。真 log4j 在运行期 classpath 上时由它作答");
    }

    @Override
    public LogBuilder withThrowable(Throwable throwable) {
        return new LevelLogBuilder(logger, level, throwable);
    }

    @Override
    public LogBuilder withLocation() {
        throw new UnsupportedOperationException(
                "LogBuilder#withLocation: 我们不产出调用点定位信息；返回 this 会让调用方以为定位已经算好了");
    }

    @Override
    public LogBuilder withLocation(StackTraceElement location) {
        throw new UnsupportedOperationException(
                "LogBuilder#withLocation(StackTraceElement): 同上——定位信息我们不渲染，给不出真值");
    }

    @Override
    public void log(CharSequence message) {
        writeText(message == null ? "null" : message.toString());
    }

    @Override
    public void log(String message) {
        writeText(message);
    }

    @Override
    public void log(String message, Object... params) {
        writeParams(message, params);
    }

    @Override
    public void log(String message, Supplier<?>... params) {
        if (!logger.isEnabled(level)) {
            return;
        }
        Object[] resolved = new Object[params == null ? 0 : params.length];
        for (int index = 0; index < resolved.length; index++) {
            resolved[index] = params[index] == null ? null : params[index].get();
        }
        writeParams(message, resolved);
    }

    @Override
    public void log(String message, Object p0) {
        writeParams(message, p0);
    }

    @Override
    public void log(String message, Object p0, Object p1) {
        writeParams(message, p0, p1);
    }

    @Override
    public void log(String message, Object p0, Object p1, Object p2) {
        writeParams(message, p0, p1, p2);
    }

    @Override
    public void log(String message, Object p0, Object p1, Object p2, Object p3) {
        writeParams(message, p0, p1, p2, p3);
    }

    @Override
    public void log(String message, Object p0, Object p1, Object p2, Object p3, Object p4) {
        writeParams(message, p0, p1, p2, p3, p4);
    }

    @Override
    public void log(String message, Object p0, Object p1, Object p2, Object p3, Object p4, Object p5) {
        writeParams(message, p0, p1, p2, p3, p4, p5);
    }

    @Override
    public void log(String message, Object p0, Object p1, Object p2, Object p3, Object p4, Object p5, Object p6) {
        writeParams(message, p0, p1, p2, p3, p4, p5, p6);
    }

    @Override
    public void log(
            String message, Object p0, Object p1, Object p2, Object p3, Object p4, Object p5, Object p6, Object p7) {
        writeParams(message, p0, p1, p2, p3, p4, p5, p6, p7);
    }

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
            Object p8) {
        writeParams(message, p0, p1, p2, p3, p4, p5, p6, p7, p8);
    }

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
            Object p9) {
        writeParams(message, p0, p1, p2, p3, p4, p5, p6, p7, p8, p9);
    }

    @Override
    public void log(Object message) {
        writeText(String.valueOf(message));
    }

    @Override
    public void log(Supplier<?> messageSupplier) {
        Objects.requireNonNull(messageSupplier, "messageSupplier");
        // 延迟求值照上游：包成 logger 认识的 java.util.function.Supplier，而不是在这里立刻 get()。
        java.util.function.Supplier<Object> deferred = messageSupplier::get;
        if (pendingThrowable == null) {
            logger.log(level, deferred);
        } else {
            logger.log(level, deferred, pendingThrowable);
        }
    }

    @Override
    public void log(Message message) {
        Objects.requireNonNull(message, "message");
        Throwable carried = pendingThrowable != null ? pendingThrowable : message.getThrowable();
        String text = message.getFormattedMessage();
        if (carried == null) {
            logger.log(level, text);
        } else {
            logger.log(level, text, carried);
        }
    }

    @Override
    public void log() {
        writeText("");
    }

    /** 只有一段文本：异常（若有）走 {@code log(Level, String, Throwable)}。 */
    private void writeText(String message) {
        if (pendingThrowable == null) {
            logger.log(level, message);
            return;
        }
        logger.log(level, message, pendingThrowable);
    }

    /**
     * 带参数：把挂上的异常追加成最后一个实参。{@code JulLogger} 按上游约定识别末尾异常，
     * 所以参数替换与异常上报都只有那一份实现，这里不另写一套 {@code {}} 替换。
     */
    private void writeParams(String message, Object... params) {
        Object[] arguments = params == null ? NO_PARAMS : params;
        if (pendingThrowable == null) {
            logger.log(level, message, arguments);
            return;
        }
        Object[] withCause = Arrays.copyOf(arguments, arguments.length + 1);
        withCause[arguments.length] = pendingThrowable;
        logger.log(level, message, withCause);
    }
}
