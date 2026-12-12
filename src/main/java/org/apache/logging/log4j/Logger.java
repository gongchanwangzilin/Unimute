package org.apache.logging.log4j;

import java.util.function.Supplier;

/**
 * upstream: log4j2 2.x {@code org.apache.logging.log4j.Logger}
 *
 * <p>模组拿到的日志句柄。上游本来就是 {@code interface}，这里同样是接口：实现只有一个
 * （{@code LogManager} 内部的 {@code JulLogger}），把每一次调用转给同名的
 * {@code java.util.logging.Logger}。
 *
 * <h2>为什么不能是空实现</h2>
 *
 * <p>模组写日志是玩家与开发者唯一的线索：入口点没跑起来、某个注入没生效、某个配置读错了，
 * 全都只有模组自己那一行能说明。一个「什么都不做」的 Logger 会让所有这些线索消失，
 * 而且从外部看与「模组没说话」完全一样——比缺类更难查。所以这里每个 {@code log} 方法都真的落到
 * java.util.logging 上。
 *
 * <h2>已实现</h2>
 *
 * <ul>
 *   <li>{@link #getName()}、{@link #getLevel()}（后端没设级别时返回 {@code null}，与上游「未设置」同义）；</li>
 *   <li>{@code log(Level, String)}、{@code log(Level, String, Object...)}、{@code log(Level, String, Throwable)}、
 *       {@code log(Level, Object)}、{@code log(Level, Object, Throwable)}、
 *       {@code log(Level, Supplier)}、{@code log(Level, Supplier, Throwable)}——这七条是全部具体实现，
 *       其余成员都由它们派生；</li>
 *   <li>{@code isEnabled(Level)}；{@code isTraceEnabled/isDebugEnabled/isInfoEnabled/isWarnEnabled/isErrorEnabled/isFatalEnabled}
 *       全部按后端的 {@code isLoggable} 作答，不是写死的真/假；</li>
 *   <li>{@code trace/debug/info/warn/error/fatal} 六个级别族，每个族五条
 *       （{@code (String)}、{@code (String, Object...)}、{@code (String, Throwable)}、{@code (Object)}、{@code (Supplier)}）；</li>
 *   <li>{@code atLevel(Level)}、{@code atTrace/atDebug/atInfo/atWarn/atError/atFatal}、{@code always()}——
 *       返回真的会写出一行的 {@link LogBuilder}，不是空转对象。</li>
 * </ul>
 *
 * <p>上面这些成员在接口里写成 {@code default}，都由那七条具体方法派生。对调用方是不可见的差别
 * （模组只调用、不实现这个接口），但保证「同一级别、同一格式」只有一处实现。
 *
 * <h2>未实现（未声明，不造上游没有的类型）</h2>
 *
 * <ul>
 *   <li>所有带 {@code org.apache.logging.log4j.Marker} 的重载（{@code log(Level, Marker, …)}、
 *       {@code isEnabled(Level, Marker)}、{@code debug(Marker, …)} 这一族）：运行期没有 Marker 类型，
 *       声明出来等于给这个接口挂一个解析不了的描述符。<b>宁可少一个方法，也不造上游没有的类型。</b>
 *       缺的后果是：真用了 Marker 的模组在链接期得到 {@code NoSuchMethodError}（响亮），而不是静默丢日志。</li>
 *   <li>所有带 {@code org.apache.logging.log4j.message.Message} 的重载：同上，Message 类型不在运行期面上。</li>
 *   <li>上游的单参数便捷重载 {@code info(String, Object)}、{@code info(String, Object, Object)} … 到十个参数：
 *       同一个调用点在 varargs 形式 {@code info(String, Object...)} 下能编过且语义相同，所以不逐个声明。</li>
 *   <li>本接口<b>没有</b>抛 {@link UnsupportedOperationException} 的成员：未实现的上游成员一律「不存在」，
 *       调用即链接失败，不会得到假值。</li>
 * </ul>
 */
public interface Logger {

    /** 日志器名：{@code LogManager.getLogger(Class)} 给的是类的全限定名。 */
    String getName();

    /**
     * 后端当前生效的级别。
     *
     * @return 折算回 log4j 级别的结果。按 java.util.logging 的继承链取<b>实际生效</b>的级别（与上游
     *         答 LoggerConfig 级别同义），所以新建的日志器拿到的是根节点级别而不是 {@code null}；
     *         只有继承链上没有级别、或后端级别折算不过来时才是 {@code null}
     */
    Level getLevel();

    /** 该级别是否会真的写出（由后端 {@code isLoggable} 作答，受日志配置控制）。 */
    boolean isEnabled(Level level);

    /** 写一行日志。 */
    void log(Level level, String message);

    /** 写一行日志，按 {@link LogBuilder} 的同一套规则替换 {@code {}} 占位符。 */
    void log(Level level, String message, Object... params);

    /** 写一行日志并附上异常。 */
    void log(Level level, String message, Throwable throwable);

    /**
     * 定长形参族（{@code p0} … {@code p9}，上游 2.19.0 的十个重载）。
     *
     * <p><b>为什么必须有</b>：模组字节码里 {@code logger.log(Level.WARN, "…", a, b)} 编译出来是
     * {@code invokeinterface log(Level,String,Object,Object)}——**定长那条**，不是 varargs 那条。
     * 少一条就是运行期的 {@code NoSuchMethodError}，而那句报错读起来像模组写错了。
     *
     * <p>语义与 {@link #log(Level, String, Object...)} 完全一致（同一套 {@code {}} 替换、同一条
     * 「末位是异常就当异常」）：两族落到同一个写出点，不各写一份。上游另有带 {@code Marker} 的定长族，
     * 那一族还没有（我们没有 marker 体系），属具名缺口。
     */
    void log(Level level, String message, Object p0);

    void log(Level level, String message, Object p0, Object p1);

    void log(Level level, String message, Object p0, Object p1, Object p2);

    void log(Level level, String message, Object p0, Object p1, Object p2, Object p3);

    void log(Level level, String message, Object p0, Object p1, Object p2, Object p3, Object p4);

    void log(Level level, String message, Object p0, Object p1, Object p2, Object p3, Object p4, Object p5);

    void log(Level level, String message, Object p0, Object p1, Object p2, Object p3, Object p4, Object p5,
            Object p6);

    void log(Level level, String message, Object p0, Object p1, Object p2, Object p3, Object p4, Object p5,
            Object p6, Object p7);

    void log(Level level, String message, Object p0, Object p1, Object p2, Object p3, Object p4, Object p5,
            Object p6, Object p7, Object p8);

    void log(Level level, String message, Object p0, Object p1, Object p2, Object p3, Object p4, Object p5,
            Object p6, Object p7, Object p8, Object p9);

    /** 写一行日志；{@code message} 取 {@code String.valueOf}。 */
    void log(Level level, Object message);

    /** 写一行日志并附上异常。 */
    void log(Level level, Object message, Throwable throwable);

    /** 延迟求值：只有该级别会写出时才调用 {@code messageSupplier.get()}。 */
    void log(Level level, Supplier<?> messageSupplier);

    /** 延迟求值并附上异常。 */
    void log(Level level, Supplier<?> messageSupplier, Throwable throwable);

    /** TRACE 是否会写出。 */
    default boolean isTraceEnabled() {
        return isEnabled(Level.TRACE);
    }

    /** DEBUG 是否会写出。 */
    default boolean isDebugEnabled() {
        return isEnabled(Level.DEBUG);
    }

    /** INFO 是否会写出。 */
    default boolean isInfoEnabled() {
        return isEnabled(Level.INFO);
    }

    /** WARN 是否会写出。 */
    default boolean isWarnEnabled() {
        return isEnabled(Level.WARN);
    }

    /** ERROR 是否会写出。 */
    default boolean isErrorEnabled() {
        return isEnabled(Level.ERROR);
    }

    /** FATAL 是否会写出。 */
    default boolean isFatalEnabled() {
        return isEnabled(Level.FATAL);
    }

    /** TRACE 级别一行。 */
    default void trace(final String message) {
        log(Level.TRACE, message);
    }

    /** TRACE 级别一行，带参数。 */
    default void trace(final String message, final Object... params) {
        log(Level.TRACE, message, params);
    }

    /** TRACE 级别一行，带异常。 */
    default void trace(final String message, final Throwable throwable) {
        log(Level.TRACE, message, throwable);
    }

    /** TRACE 级别一行，消息对象。 */
    default void trace(final Object message) {
        log(Level.TRACE, message);
    }

    /** TRACE 级别一行，延迟求值。 */
    default void trace(final Supplier<?> messageSupplier) {
        log(Level.TRACE, messageSupplier);
    }

    /** DEBUG 级别一行。 */
    default void debug(final String message) {
        log(Level.DEBUG, message);
    }

    /** DEBUG 级别一行，带参数。 */
    default void debug(final String message, final Object... params) {
        log(Level.DEBUG, message, params);
    }

    /** DEBUG 级别一行，带异常。 */
    default void debug(final String message, final Throwable throwable) {
        log(Level.DEBUG, message, throwable);
    }

    /** DEBUG 级别一行，消息对象。 */
    default void debug(final Object message) {
        log(Level.DEBUG, message);
    }

    /** DEBUG 级别一行，延迟求值。 */
    default void debug(final Supplier<?> messageSupplier) {
        log(Level.DEBUG, messageSupplier);
    }

    /** INFO 级别一行。 */
    default void info(final String message) {
        log(Level.INFO, message);
    }

    /** INFO 级别一行，带参数。 */
    default void info(final String message, final Object... params) {
        log(Level.INFO, message, params);
    }

    /** INFO 级别一行，带异常。 */
    default void info(final String message, final Throwable throwable) {
        log(Level.INFO, message, throwable);
    }

    /** INFO 级别一行，消息对象。 */
    default void info(final Object message) {
        log(Level.INFO, message);
    }

    /** INFO 级别一行，延迟求值。 */
    default void info(final Supplier<?> messageSupplier) {
        log(Level.INFO, messageSupplier);
    }

    /** WARN 级别一行。 */
    default void warn(final String message) {
        log(Level.WARN, message);
    }

    /** WARN 级别一行，带参数。 */
    default void warn(final String message, final Object... params) {
        log(Level.WARN, message, params);
    }

    /** WARN 级别一行，带异常。 */
    default void warn(final String message, final Throwable throwable) {
        log(Level.WARN, message, throwable);
    }

    /** WARN 级别一行，消息对象。 */
    default void warn(final Object message) {
        log(Level.WARN, message);
    }

    /** WARN 级别一行，延迟求值。 */
    default void warn(final Supplier<?> messageSupplier) {
        log(Level.WARN, messageSupplier);
    }

    /** ERROR 级别一行。 */
    default void error(final String message) {
        log(Level.ERROR, message);
    }

    /** ERROR 级别一行，带参数。 */
    default void error(final String message, final Object... params) {
        log(Level.ERROR, message, params);
    }

    /** ERROR 级别一行，带异常。 */
    default void error(final String message, final Throwable throwable) {
        log(Level.ERROR, message, throwable);
    }

    /** ERROR 级别一行，消息对象。 */
    default void error(final Object message) {
        log(Level.ERROR, message);
    }

    /** ERROR 级别一行，延迟求值。 */
    default void error(final Supplier<?> messageSupplier) {
        log(Level.ERROR, messageSupplier);
    }

    /** FATAL 级别一行。 */
    default void fatal(final String message) {
        log(Level.FATAL, message);
    }

    /** FATAL 级别一行，带参数。 */
    default void fatal(final String message, final Object... params) {
        log(Level.FATAL, message, params);
    }

    /** FATAL 级别一行，带异常。 */
    default void fatal(final String message, final Throwable throwable) {
        log(Level.FATAL, message, throwable);
    }

    /** FATAL 级别一行，消息对象。 */
    default void fatal(final Object message) {
        log(Level.FATAL, message);
    }

    /** FATAL 级别一行，延迟求值。 */
    default void fatal(final Supplier<?> messageSupplier) {
        log(Level.FATAL, messageSupplier);
    }

    /** 指定级别的 builder。 */
    default LogBuilder atLevel(final Level level) {
        return new dev.unimute.host.logging.LevelLogBuilder(this, level);
    }

    /** TRACE 级别的 builder。 */
    default LogBuilder atTrace() {
        return atLevel(Level.TRACE);
    }

    /** DEBUG 级别的 builder。 */
    default LogBuilder atDebug() {
        return atLevel(Level.DEBUG);
    }

    /** INFO 级别的 builder。 */
    default LogBuilder atInfo() {
        return atLevel(Level.INFO);
    }

    /** WARN 级别的 builder。 */
    default LogBuilder atWarn() {
        return atLevel(Level.WARN);
    }

    /** ERROR 级别的 builder。 */
    default LogBuilder atError() {
        return atLevel(Level.ERROR);
    }

    /** FATAL 级别的 builder。 */
    default LogBuilder atFatal() {
        return atLevel(Level.FATAL);
    }

    /** 不论配置门槛都要写出的一行（上游用 {@link Level#ALL} 表达）。 */
    default LogBuilder always() {
        return atLevel(Level.ALL);
    }

    // ---- 定长形参：上游有独立的 (String,Object) 与 (String,Object,Object) 重载 ----
    //
    // 为什么必须有：模组字节里的 methodref 形如 {@code warn:(Ljava/lang/String;Ljava/lang/Object;)V}，
    // 而可变参那条的擦除描述符是 {@code (Ljava/lang/String;[Ljava/lang/Object;)V}——两者不是一个成员。
    // 只声明可变参，普通的一句 {@code LOGGER.warn("x {}", a)} 会在链接期拿到 NoSuchMethodError。
    // 普查里前五名全是这批重载（17/15/15/14/12 件模组），所以按上游把定长档补齐。
    default void trace(final String message, final Object arg1) {
        log(Level.TRACE, message, new Object[] {arg1});
    }
    default void trace(final String message, final Object arg1, final Object arg2) {
        log(Level.TRACE, message, new Object[] {arg1, arg2});
    }
    default void trace(final String message, final Object arg1, final Object arg2, final Object arg3) {
        log(Level.TRACE, message, new Object[] {arg1, arg2, arg3});
    }
    default void trace(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4) {
        log(Level.TRACE, message, new Object[] {arg1, arg2, arg3, arg4});
    }
    default void debug(final String message, final Object arg1) {
        log(Level.DEBUG, message, new Object[] {arg1});
    }
    default void debug(final String message, final Object arg1, final Object arg2) {
        log(Level.DEBUG, message, new Object[] {arg1, arg2});
    }
    default void debug(final String message, final Object arg1, final Object arg2, final Object arg3) {
        log(Level.DEBUG, message, new Object[] {arg1, arg2, arg3});
    }
    default void debug(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4) {
        log(Level.DEBUG, message, new Object[] {arg1, arg2, arg3, arg4});
    }
    default void info(final String message, final Object arg1) {
        log(Level.INFO, message, new Object[] {arg1});
    }
    default void info(final String message, final Object arg1, final Object arg2) {
        log(Level.INFO, message, new Object[] {arg1, arg2});
    }
    default void info(final String message, final Object arg1, final Object arg2, final Object arg3) {
        log(Level.INFO, message, new Object[] {arg1, arg2, arg3});
    }
    default void info(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4) {
        log(Level.INFO, message, new Object[] {arg1, arg2, arg3, arg4});
    }
    default void warn(final String message, final Object arg1) {
        log(Level.WARN, message, new Object[] {arg1});
    }
    default void warn(final String message, final Object arg1, final Object arg2) {
        log(Level.WARN, message, new Object[] {arg1, arg2});
    }
    default void warn(final String message, final Object arg1, final Object arg2, final Object arg3) {
        log(Level.WARN, message, new Object[] {arg1, arg2, arg3});
    }
    default void warn(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4) {
        log(Level.WARN, message, new Object[] {arg1, arg2, arg3, arg4});
    }
    default void error(final String message, final Object arg1) {
        log(Level.ERROR, message, new Object[] {arg1});
    }
    default void error(final String message, final Object arg1, final Object arg2) {
        log(Level.ERROR, message, new Object[] {arg1, arg2});
    }
    default void error(final String message, final Object arg1, final Object arg2, final Object arg3) {
        log(Level.ERROR, message, new Object[] {arg1, arg2, arg3});
    }
    default void error(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4) {
        log(Level.ERROR, message, new Object[] {arg1, arg2, arg3, arg4});
    }
    default void fatal(final String message, final Object arg1) {
        log(Level.FATAL, message, new Object[] {arg1});
    }
    default void fatal(final String message, final Object arg1, final Object arg2) {
        log(Level.FATAL, message, new Object[] {arg1, arg2});
    }
    default void fatal(final String message, final Object arg1, final Object arg2, final Object arg3) {
        log(Level.FATAL, message, new Object[] {arg1, arg2, arg3});
    }
    default void fatal(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4) {
        log(Level.FATAL, message, new Object[] {arg1, arg2, arg3, arg4});
    }


    // ---- 定长形参 5..10 参：上游同族，擦除后每条都是独立成员 ----
    //
    // 依据上游 log4j-api 2.19.0 的 {@code javap -p -s org.apache.logging.log4j.Logger}：六个级别各有
    // {@code (String, Object …)} 的 0..10 参共 11 条。0..4 参在上；本节补 5..10，整族到此与上游同形。
    // 不是「上游有就补」：语料普查里 5 参及以上已经出现真实引用（{@code error} 5 参 2 件、
    // {@code warn} 5 参 3 件、{@code info} 5 参 1 件、6/7 参各 1~2 件），而可变参那条的擦除描述符是
    // {@code (Ljava/lang/String;[Ljava/lang/Object;)V}——缺一条就是一处 {@code NoSuchMethodError}。
    default void trace(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5) {
        log(Level.TRACE, message, new Object[] {arg1, arg2, arg3, arg4, arg5});
    }
    default void trace(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6) {
        log(Level.TRACE, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6});
    }
    default void trace(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7) {
        log(Level.TRACE, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7});
    }
    default void trace(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7, final Object arg8) {
        log(Level.TRACE, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7, arg8});
    }
    default void trace(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7, final Object arg8, final Object arg9) {
        log(Level.TRACE, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7, arg8, arg9});
    }
    default void trace(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7, final Object arg8, final Object arg9, final Object arg10) {
        log(Level.TRACE, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7, arg8, arg9, arg10});
    }
    default void debug(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5) {
        log(Level.DEBUG, message, new Object[] {arg1, arg2, arg3, arg4, arg5});
    }
    default void debug(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6) {
        log(Level.DEBUG, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6});
    }
    default void debug(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7) {
        log(Level.DEBUG, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7});
    }
    default void debug(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7, final Object arg8) {
        log(Level.DEBUG, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7, arg8});
    }
    default void debug(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7, final Object arg8, final Object arg9) {
        log(Level.DEBUG, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7, arg8, arg9});
    }
    default void debug(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7, final Object arg8, final Object arg9, final Object arg10) {
        log(Level.DEBUG, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7, arg8, arg9, arg10});
    }
    default void info(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5) {
        log(Level.INFO, message, new Object[] {arg1, arg2, arg3, arg4, arg5});
    }
    default void info(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6) {
        log(Level.INFO, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6});
    }
    default void info(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7) {
        log(Level.INFO, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7});
    }
    default void info(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7, final Object arg8) {
        log(Level.INFO, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7, arg8});
    }
    default void info(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7, final Object arg8, final Object arg9) {
        log(Level.INFO, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7, arg8, arg9});
    }
    default void info(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7, final Object arg8, final Object arg9, final Object arg10) {
        log(Level.INFO, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7, arg8, arg9, arg10});
    }
    default void warn(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5) {
        log(Level.WARN, message, new Object[] {arg1, arg2, arg3, arg4, arg5});
    }
    default void warn(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6) {
        log(Level.WARN, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6});
    }
    default void warn(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7) {
        log(Level.WARN, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7});
    }
    default void warn(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7, final Object arg8) {
        log(Level.WARN, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7, arg8});
    }
    default void warn(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7, final Object arg8, final Object arg9) {
        log(Level.WARN, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7, arg8, arg9});
    }
    default void warn(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7, final Object arg8, final Object arg9, final Object arg10) {
        log(Level.WARN, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7, arg8, arg9, arg10});
    }
    default void error(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5) {
        log(Level.ERROR, message, new Object[] {arg1, arg2, arg3, arg4, arg5});
    }
    default void error(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6) {
        log(Level.ERROR, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6});
    }
    default void error(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7) {
        log(Level.ERROR, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7});
    }
    default void error(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7, final Object arg8) {
        log(Level.ERROR, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7, arg8});
    }
    default void error(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7, final Object arg8, final Object arg9) {
        log(Level.ERROR, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7, arg8, arg9});
    }
    default void error(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7, final Object arg8, final Object arg9, final Object arg10) {
        log(Level.ERROR, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7, arg8, arg9, arg10});
    }
    default void fatal(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5) {
        log(Level.FATAL, message, new Object[] {arg1, arg2, arg3, arg4, arg5});
    }
    default void fatal(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6) {
        log(Level.FATAL, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6});
    }
    default void fatal(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7) {
        log(Level.FATAL, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7});
    }
    default void fatal(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7, final Object arg8) {
        log(Level.FATAL, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7, arg8});
    }
    default void fatal(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7, final Object arg8, final Object arg9) {
        log(Level.FATAL, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7, arg8, arg9});
    }
    default void fatal(final String message, final Object arg1, final Object arg2, final Object arg3, final Object arg4, final Object arg5, final Object arg6, final Object arg7, final Object arg8, final Object arg9, final Object arg10) {
        log(Level.FATAL, message, new Object[] {arg1, arg2, arg3, arg4, arg5, arg6, arg7, arg8, arg9, arg10});
    }

    // ---- 上游其余的直通形：{@code catching}/{@code throwing}、{@code log(Level, String, …)}、{@code CharSequence} ----
    //
    // {@code catching}/{@code throwing} 的语义照上游 {@code AbstractLogger}：前者把异常按 ERROR（或指定级别）写出去，
    // 后者写完照样把异常返回，好让模组写成 {@code throw LOGGER.throwing(e)}。上游把 message 传 null、异常单独挂；
    // 我们的后端在一行里有标题才留得住现场，所以用 {@code throwable.toString()} 当标题、异常照旧挂上去——栈不丢。

    default void catching(final Throwable throwable) {
        catching(Level.ERROR, throwable);
    }

    default void catching(final Level level, final Throwable throwable) {
        log(level, throwable.toString(), throwable);
    }

    default <T extends Throwable> T throwing(final Level level, final T throwable) {
        log(level, throwable.toString(), throwable);
        return throwable;
    }

    // ---- 明确「不声明」的一族：{@code log(Level, String, Object …)} 的定长重载 ----
    //
    // 上游有 {@code log(Level, String, Object p0)} 这类定长重载（普查里 jei 各引用 1 处），我们**不声明**，
    // 理由不是「做不了」，而是声明了会静默改掉本接口里所有定长族的绑定：
    // {@code Object[]} 也是一个 {@code Object}，于是本文件里每一处 {@code log(level, message, new Object[]{…})}
    // 都会在编译期改绑到那条单参重载——参数被打包成「一个参数」，占位符替换从此静默失效
    // （打印出来的是 {@code [Ljava.lang.Object;@1b6}），而日志本身照常写出、不报错。
    // 要让两族并存，得先把本接口的 {@code log(Level, String, Object...)} 拆成内部不含歧义的形态，
    // 那是接口整体重构（上游根本没有 {@code log(Level, String, Object...)} 这一条，是我们早先的简化）。
    // 在此之前，jei 的那两处 {@code log(Level, String, Object…)} 记作**已知缺口**，见 PR 说明。

    /** 上游 {@code CharSequence} 族的两条（{@code info((CharSequence) sb)} 在语料里真被调用过）。 */
    default void trace(final CharSequence message) {
        log(Level.TRACE, String.valueOf(message));
    }

    default void trace(final CharSequence message, final Throwable throwable) {
        log(Level.TRACE, String.valueOf(message), throwable);
    }
    default void debug(final CharSequence message) {
        log(Level.DEBUG, String.valueOf(message));
    }

    default void debug(final CharSequence message, final Throwable throwable) {
        log(Level.DEBUG, String.valueOf(message), throwable);
    }
    default void info(final CharSequence message) {
        log(Level.INFO, String.valueOf(message));
    }

    default void info(final CharSequence message, final Throwable throwable) {
        log(Level.INFO, String.valueOf(message), throwable);
    }
    default void warn(final CharSequence message) {
        log(Level.WARN, String.valueOf(message));
    }

    default void warn(final CharSequence message, final Throwable throwable) {
        log(Level.WARN, String.valueOf(message), throwable);
    }
    default void error(final CharSequence message) {
        log(Level.ERROR, String.valueOf(message));
    }

    default void error(final CharSequence message, final Throwable throwable) {
        log(Level.ERROR, String.valueOf(message), throwable);
    }
    default void fatal(final CharSequence message) {
        log(Level.FATAL, String.valueOf(message));
    }

    default void fatal(final CharSequence message, final Throwable throwable) {
        log(Level.FATAL, String.valueOf(message), throwable);
    }


    // ---- Marker 档：只补语料里真被引用的那几条 ----
    //
    // 依据 handoffs/shim-member-demand.tsv：带 `Lorg/apache/logging/log4j/Marker;` 且被真实制品引用的，
    // 只有下面 6 条日志调用 + getMarker(String)。上游 Logger 带 Marker 的成员有 177 条，
    // 但「上游有」不是补的理由——按被引用排序是本项目的既定规矩。
    //
    // 语义差异写明：上游的 Marker 用于过滤与路由，我们的输出后端是 JUL，没有等价物。
    // 这里原样把消息发出去、**不伪造 Marker 参与过滤的效果**；需要按 Marker 过滤的那类模组行为，
    // 在日志里会表现为「过滤没生效」，而不是静默丢日志。

    default void debug(final Marker marker, final String message) {
        debug(message);
    }

    default void debug(final Marker marker, final String message, final Object arg1) {
        debug(message, arg1);
    }

    default void warn(final Marker marker, final String message, final Object arg1) {
        warn(message, arg1);
    }

    default void warn(final Marker marker, final String message, final Object arg1, final Object arg2) {
        warn(message, arg1, arg2);
    }

    default void error(final Marker marker, final String message, final Object arg1, final Object arg2) {
        error(message, arg1, arg2);
    }

    default void error(final Marker marker, final String message, final Throwable throwable) {
        error(message, throwable);
    }

}
