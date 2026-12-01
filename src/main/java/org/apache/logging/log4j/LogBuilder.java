package org.apache.logging.log4j;

import java.util.function.Supplier;

/**
 * upstream: log4j2 2.x {@code org.apache.logging.log4j.LogBuilder}
 *
 * <p>{@code logger.atInfo().log("x {}", value)} 这条写法的中间对象。上游的 builder 是**真正写日志的地方**：
 * 级别在构造时记下来，{@code log(...)} 立刻产出那一条记录。这里照做——绝不允许返回 {@code this} 空转，
 * 那等于把模组的日志静默丢掉，而调用方还以为写成功了。
 *
 * <h2>已实现</h2>
 *
 * <ul>
 *   <li>{@code getLogger()}、{@code getLevel()}、{@code withLevel(Level)}（返回换了级别的新 builder，与上游一致）；</li>
 *   <li>{@code log(String)}、{@code log(CharSequence)}、{@code log(Object)}、{@code log(String, Object...)}、
 *       {@code log(String, Throwable)}、{@code log(Object, Throwable)}、{@code log(Supplier)}、
 *       {@code log(Supplier, Throwable)}——八个重载全部转给 {@link Logger} 的对应方法，
 *       级别取自构造本对象的那一级；</li>
 *   <li>{@code logAndThrow(Throwable)}——先写出这一行（含该异常的栈），再把异常抛出。</li>
 * </ul>
 *
 * <p>{@code {}} 占位符的替换由 {@link Logger#log(Level, String, Object...)} 实现，本类只按级别转交，
 * 保证「同一个调用写在 builder 里还是直接写在 logger 上」产出完全一致的一行。
 *
 * <h2>未实现（未声明）</h2>
 *
 * <ul>
 *   <li>{@code log(Message)} / {@code log(Message, Throwable)} / {@code log(String, Supplier...)}：
 *       前两个要 {@code org.apache.logging.log4j.message.Message} 类型（运行期不存在），
 *       第三个会与 {@code log(String, Object...)} 在同一个调用点上产生歧义，且上游本身也把它标成易混淆形态。</li>
 *   <li>{@code withMarker(Marker)}：要 Marker 类型，运行期不存在。</li>
 *   <li>本类<b>没有</b>抛 {@link UnsupportedOperationException} 的成员：未实现的上游成员一律未声明，
 *       调用即链接失败（响亮），不返回假值。</li>
 * </ul>
 */
public final class LogBuilder {

    private final Logger logger;

    private final Level level;

    /**
     * @param logger 真正的写出方
     * @param level  本次要写的级别
     */
    public LogBuilder(final Logger logger, final Level level) {
        this.logger = logger;
        this.level = level;
    }

    /** 写出方。 */
    public Logger getLogger() {
        return logger;
    }

    /** 本次要写的级别。 */
    public Level getLevel() {
        return level;
    }

    /** 换一个级别；不修改本对象，返回新 builder（上游同样如此）。 */
    public LogBuilder withLevel(final Level newLevel) {
        return new LogBuilder(logger, newLevel);
    }

    /** 写一行。 */
    public void log(final String message) {
        logger.log(level, message);
    }

    /** 写一行；{@code CharSequence} 取 {@code toString()}。 */
    public void log(final CharSequence message) {
        logger.log(level, message.toString());
    }

    /** 写一行；消息取 {@code String.valueOf}。 */
    public void log(final Object message) {
        logger.log(level, message);
    }

    /** 写一行，替换 {@code {}} 占位符。 */
    public void log(final String message, final Object... params) {
        logger.log(level, message, params);
    }

    /** 写一行并附上异常。 */
    public void log(final String message, final Throwable throwable) {
        logger.log(level, message, throwable);
    }

    /** 写一行并附上异常。 */
    public void log(final Object message, final Throwable throwable) {
        logger.log(level, message, throwable);
    }

    /** 延迟求值：只有该级别会写出时才调用 {@code messageSupplier.get()}。 */
    public void log(final Supplier<?> messageSupplier) {
        logger.log(level, messageSupplier);
    }

    /** 延迟求值并附上异常。 */
    public void log(final Supplier<?> messageSupplier, final Throwable throwable) {
        logger.log(level, messageSupplier, throwable);
    }

    /**
     * 写出这一行（异常的栈一起写出），然后把异常抛出。
     *
     * @return 不会返回：本方法总是以抛出结束，返回类型只为了 {@code throw builder.logAndThrow(e)} 的写法
     */
    public <T extends Throwable> T logAndThrow(final T throwable) throws T {
        logger.log(level, throwable.getMessage(), throwable);
        throw throwable;
    }
}
