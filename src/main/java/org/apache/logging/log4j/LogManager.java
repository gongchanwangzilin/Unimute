package org.apache.logging.log4j;

import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * upstream: log4j2 2.x {@code org.apache.logging.log4j.LogManager}
 *
 * <p>模组取日志器的入口。真实制品真跑时，几乎所有模组入口点的第一行都是
 * {@code private static final Logger LOGGER = LogManager.getLogger(...)}；这个类不在，入口点类就
 * {@code MOD_CLASS_UNRESOLVED}（缺 {@code org.apache.logging.log4j.LogManager}），于是<b>所有</b>模组都跑不起来。
 *
 * <h2>后端是 java.util.logging，不是空实现</h2>
 *
 * <p>{@code LogManager.getLogger(name)} 返回的实现把每次调用转给
 * {@code java.util.logging.Logger.getLogger(name)}：级别按 {@link Level} 折算
 * （FATAL/ERROR→{@code SEVERE}、WARN→{@code WARNING}、INFO→{@code INFO}、DEBUG→{@code FINE}、
 * TRACE→{@code FINER}、ALL→{@code ALL}、OFF→{@code OFF}），异常走 {@code log(Level, String, Throwable)}，
 * 参数化消息真的把 {@code {}} 换掉。日志真的会被写出——模组的日志是唯一的线索，吞掉比没有更糟。
 *
 * <p>数个 DEBUG/TRACE 是否可见由 java.util.logging 的配置（根本日志器的级别、handler）决定，
 * 与上游 log4j 由配置文件决定是同一件事；本类不替宿主改日志级别，也不替宿主决定输出格式。
 *
 * <p>同一个名字永远拿到同一个实例（{@code ConcurrentHashMap} 缓存）：上游语义如此，而且缓存持有强引用，
 * 顺带解决 java.util.logging 只持弱引用、日志器被 GC 掉之后级别与 handler 一起丢失的问题。
 *
 * <h2>已实现</h2>
 *
 * <ul>
 *   <li>{@link #getLogger()}——用 {@code StackWalker} 推断调用方类名；推不出来时用 {@value #FALLBACK_LOGGER_NAME}（见下）；</li>
 *   <li>{@code getLogger(String)}、{@code getLogger(String, ClassLoader)}、{@code getLogger(Class)}、
 *       {@code getLogger(Class, ClassLoader)}；</li>
 *   <li>{@link #exists()}（java.util.logging 的日志系统永远在，答 {@code true} 是事实不是兜底）、
 *       {@link #isShutdown()}（我们从不销毁日志后端，答 {@code false}）。</li>
 * </ul>
 *
 * <h2>未实现（声明了但调用即抛 {@link UnsupportedOperationException}）</h2>
 *
 * <ul>
 *   <li>{@link #shutdown()}：上游销毁整个 LoggerContext。我们<b>不</b>销毁日志后端——模组在退出阶段
 *       写的日志恰恰是最要紧的那几行，销毁之后它们会无声消失。与其假装完成，不如在这里响亮失败；</li>
 * </ul>
 *
 * <h2>未实现（未声明，不造上游没有的类型）</h2>
 *
 * <ul>
 *   <li>{@code getContext(...)}、{@code getFactory()}、{@code setContextFactory(...)}、
 *       {@code getFormatterLogger(...)}：形参与返回类型是 {@code LoggerContext}/{@code LoggerContextFactory} 等
 *       log4j 内部类型，运行期不存在。声明出来等于挂一堆解析不了的描述符，所以不声明——
 *       真调用会得到链接期错误（响亮），不是假值。</li>
 *   <li>{@code getLogger(String, Message)} 与带 {@code Marker} 的重载：同上，Message/Marker 类型不存在。</li>
 * </ul>
 *
 * <h2>无参 {@code getLogger()} 的兜底</h2>
 *
 * <p>调用栈里第一帧不在本类、也不在 {@code java.} 下的类名即答案（{@code lambda$…} 帧沿用其外层类名，
 * 不跳过）。拿不到时（例如从纯 java 框架反射进来，栈上只剩 {@code java.} 帧）用
 * {@value #FALLBACK_LOGGER_NAME}——这个兜底**写在日志器名里**，不会静默改变任何行为，只是让这一类调用
 * 在日志里可辨认。
 */
public final class LogManager {

    /** 推断不出调用方类名时用的日志器名。名字里就写着这是兜底，看日志的人不会误认成某个类。 */
    private static final String FALLBACK_LOGGER_NAME = "unimute";

    /** 名字 → 日志器。强引用缓存：上游同名同实例，java.util.logging 那边只持弱引用。 */
    private static final java.util.Map<String, Logger> LOGGERS = new ConcurrentHashMap<>();

    private LogManager() {
    }

    /** 取调用方类的日志器；调用方推断不出来时用 {@value #FALLBACK_LOGGER_NAME}。 */
    public static Logger getLogger() {
        return getLogger(inferCallerName());
    }

    /** 按名字取日志器；同名永远同实例。 */
    public static Logger getLogger(final String name) {
        return LOGGERS.computeIfAbsent(name, LogManager::newJulLogger);
    }

    /**
     * 按名字取日志器。
     *
     * <p>{@code classLoader} 在 java.util.logging 里没有对应概念：那边按名字全局一张表，不存在按加载器分区的
     * 日志器命名空间。上游需要它是为了在指定加载器里找 {@code ExtendedLogger} 实现与插件；我们只有一种实现，
     * 所以参数接受但不改变结果——这是已知差异，写在文档里而不是假装用上了它。
     */
    public static Logger getLogger(final String name, final ClassLoader classLoader) {
        return getLogger(name);
    }

    /** 按类的全限定名取日志器。 */
    public static Logger getLogger(final Class<?> clazz) {
        return getLogger(clazz.getName());
    }

    /** 按类的全限定名取日志器；{@code classLoader} 同上，不改变结果。 */
    public static Logger getLogger(final Class<?> clazz, final ClassLoader classLoader) {
        return getLogger(clazz.getName());
    }

    /** java.util.logging 的日志系统随 JVM 启动即存在，所以这里答「在」。 */
    public static boolean exists() {
        return true;
    }

    /** 我们从不销毁日志后端（见 {@link #shutdown()}），所以永远不会处于已关闭状态。 */
    public static boolean isShutdown() {
        return false;
    }

    /**
     * 上游会销毁整个 LoggerContext。
     *
     * @throws UnsupportedOperationException 总是抛出：销毁日志后端会让模组在退出阶段写的那几行无声消失，
     *                                       而那是排查崩溃时最要紧的线索。宁可在调用点响亮失败。
     */
    public static void shutdown() {
        throw new UnsupportedOperationException(
                "unimute 不销毁日志后端：LogManager.shutdown() 会让模组在退出阶段的日志无声消失，"
                        + "这是故意不实现的成员（见 org.apache.logging.log4j.LogManager 的 javadoc）");
    }

    /** 调用栈里第一个既不是本类、也不是 {@code java.} 的帧的类名；取不到时给兜底名。 */
    private static String inferCallerName() {
        return StackWalker.getInstance()
                .walk(frames -> frames
                        .filter(frame -> !LogManager.class.getName().equals(frame.getClassName()))
                        .filter(frame -> !frame.getClassName().startsWith("java."))
                        .findFirst()
                        .map(StackWalker.StackFrame::getClassName)
                        .orElse(FALLBACK_LOGGER_NAME));
    }

    private static Logger newJulLogger(final String name) {
        return new JulLogger(name);
    }

    /** 把 {@link Logger} 的每一次调用转给同名 {@code java.util.logging.Logger} 的实现。 */
    private static final class JulLogger implements Logger {

        private static final Object[] NO_PARAMS = new Object[0];

        /** java.util.logging 的级别名 → 我们的级别。CONFIG/FINEST 没有对应的 log4j 常量，按相邻档折算。 */
        private static final java.util.Map<String, Level> KNOWN_LEVELS = java.util.Map.of(
                "OFF", Level.OFF,
                "SEVERE", Level.ERROR,
                "WARNING", Level.WARN,
                "INFO", Level.INFO,
                "CONFIG", Level.DEBUG,
                "FINE", Level.DEBUG,
                "FINER", Level.TRACE,
                "FINEST", Level.TRACE,
                "ALL", Level.ALL);

        private final String name;

        private final java.util.logging.Logger backend;

        private JulLogger(final String name) {
            this.name = name;
            this.backend = java.util.logging.Logger.getLogger(name);
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public Level getLevel() {
            java.util.logging.Level configured = effectiveBackendLevel();
            return KNOWN_LEVELS.get(configured == null ? "" : configured.getName());
        }

        /**
         * 后端实际生效的级别：java.util.logging 允许一个日志器不设级别而继承父节点，上游 log4j 的
         * {@code getLevel()} 答的是「生效值」而不是「有没有设过」，所以这里顺着继承链走到第一个设了级别的节点
         * （根日志器默认 INFO）。链上没有级别时返回 {@code null}——那是后端被配置成「无级别」的极端情形，
         * 我们不编一个值出来。
         */
        private java.util.logging.Level effectiveBackendLevel() {
            java.util.logging.Logger walker = backend;
            java.util.logging.Level configured = walker.getLevel();
            for (int guard = 0; configured == null && walker.getParent() != null && guard < 64; guard++) {
                walker = walker.getParent();
                configured = walker.getLevel();
            }
            return configured;
        }

        @Override
        public boolean isEnabled(final Level level) {
            return level.intValue() > Level.OFF.intValue() && backend.isLoggable(backendLevel(level));
        }

        @Override
        public void log(final Level level, final String message) {
            write(level, message, null);
        }

        @Override
        public void log(final Level level, final String message, final Object... params) {
            logArgs(level, message, params);
        }

        /**
         * varargs 与定长两族**共用的唯一落地**：{@code {}} 替换与「末位是异常就当异常」只在这里写一次。
         *
         * <p>为什么不把定长族直接写成 {@code log(level, message, new Object[] {p0})}：那样会选中
         * {@code log(Level, String, Object)} 这条定长重载（{@code Object[]} 也是 {@code Object}），
         * 递归进同一个方法。换一个名字是这类重载族的标准做法（上游 {@code AbstractLogger} 也是
         * 定长族与 varargs 族一起落到 {@code logMessage}）。
         */
        private void logArgs(final Level level, final String message, final Object[] params) {
            String text = message == null ? "null" : message;
            Object[] arguments = Objects.requireNonNullElse(params, NO_PARAMS);
            Throwable throwable = arguments.length > placeholderCount(text) ? trailingThrowable(arguments) : null;
            Object[] consumed = throwable == null ? arguments : Arrays.copyOf(arguments, arguments.length - 1);
            write(level, substitute(text, consumed), throwable);
        }

        @Override
        public void log(final Level level, final String message, final Object p0) {
            logArgs(level, message, new Object[] {p0});
        }

        @Override
        public void log(final Level level, final String message, final Object p0, final Object p1) {
            logArgs(level, message, new Object[] {p0, p1});
        }

        @Override
        public void log(final Level level, final String message, final Object p0, final Object p1, final Object p2) {
            logArgs(level, message, new Object[] {p0, p1, p2});
        }

        @Override
        public void log(final Level level, final String message, final Object p0, final Object p1, final Object p2,
                final Object p3) {
            logArgs(level, message, new Object[] {p0, p1, p2, p3});
        }

        @Override
        public void log(final Level level, final String message, final Object p0, final Object p1, final Object p2,
                final Object p3, final Object p4) {
            logArgs(level, message, new Object[] {p0, p1, p2, p3, p4});
        }

        @Override
        public void log(final Level level, final String message, final Object p0, final Object p1, final Object p2,
                final Object p3, final Object p4, final Object p5) {
            logArgs(level, message, new Object[] {p0, p1, p2, p3, p4, p5});
        }

        @Override
        public void log(final Level level, final String message, final Object p0, final Object p1, final Object p2,
                final Object p3, final Object p4, final Object p5, final Object p6) {
            logArgs(level, message, new Object[] {p0, p1, p2, p3, p4, p5, p6});
        }

        @Override
        public void log(final Level level, final String message, final Object p0, final Object p1, final Object p2,
                final Object p3, final Object p4, final Object p5, final Object p6, final Object p7) {
            logArgs(level, message, new Object[] {p0, p1, p2, p3, p4, p5, p6, p7});
        }

        @Override
        public void log(final Level level, final String message, final Object p0, final Object p1, final Object p2,
                final Object p3, final Object p4, final Object p5, final Object p6, final Object p7, final Object p8) {
            logArgs(level, message, new Object[] {p0, p1, p2, p3, p4, p5, p6, p7, p8});
        }

        @Override
        public void log(final Level level, final String message, final Object p0, final Object p1, final Object p2,
                final Object p3, final Object p4, final Object p5, final Object p6, final Object p7, final Object p8,
                final Object p9) {
            logArgs(level, message, new Object[] {p0, p1, p2, p3, p4, p5, p6, p7, p8, p9});
        }

        @Override
        public void log(final Level level, final String message, final Throwable throwable) {
            write(level, message, throwable);
        }

        @Override
        public void log(final Level level, final Object message) {
            write(level, String.valueOf(message), null);
        }

        @Override
        public void log(final Level level, final Object message, final Throwable throwable) {
            write(level, String.valueOf(message), throwable);
        }

        @Override
        public void log(final Level level, final Supplier<?> messageSupplier) {
            if (isEnabled(level)) {
                write(level, String.valueOf(messageSupplier.get()), null);
            }
        }

        @Override
        public void log(final Level level, final Supplier<?> messageSupplier, final Throwable throwable) {
            if (isEnabled(level)) {
                write(level, String.valueOf(messageSupplier.get()), throwable);
            }
        }

        /**
         * 唯一的写出点：级别门槛先过（与上游 {@code AbstractLogger#log} 的 {@code if (isEnabled(...))} 同判据），
         * 再过 java.util.logging。两处都判不是重复：{@code Level.OFF} 在后端只是「最大数值的普通级别」，
         * 后端日志器自己配成 {@code ALL} 时它照样会写出——上游语义是 OFF 一律不写。
         */
        private void write(final Level level, final String message, final Throwable throwable) {
            if (isEnabled(level)) {
                backend.log(backendLevel(level), message, throwable);
            }
        }

        @Override
        public String toString() {
            return name;
        }

        /** log4j 级别 → java.util.logging 级别。数值档位按上游常量排，自定义级别走数值区间。 */
        private static java.util.logging.Level backendLevel(final Level level) {
            return switch (level.name()) {
                case "OFF" -> java.util.logging.Level.OFF;
                case "FATAL", "ERROR" -> java.util.logging.Level.SEVERE;
                case "WARN" -> java.util.logging.Level.WARNING;
                case "INFO" -> java.util.logging.Level.INFO;
                case "DEBUG" -> java.util.logging.Level.FINE;
                case "TRACE" -> java.util.logging.Level.FINER;
                case "ALL" -> java.util.logging.Level.ALL;
                default -> numericLevel(level.intValue());
            };
        }

        /** 上游 {@code Level.forName} 造出来的自定义级别：按数值落进相邻档。 */
        private static java.util.logging.Level numericLevel(final int value) {
            if (value <= Level.OFF.intValue()) {
                return java.util.logging.Level.OFF;
            }
            if (value < Level.WARN.intValue()) {
                return java.util.logging.Level.SEVERE;
            }
            if (value < Level.INFO.intValue()) {
                return java.util.logging.Level.WARNING;
            }
            if (value < Level.DEBUG.intValue()) {
                return java.util.logging.Level.INFO;
            }
            if (value < Level.TRACE.intValue()) {
                return java.util.logging.Level.FINE;
            }
            return java.util.logging.Level.FINER;
        }

        /** 未被反斜杠转义的 {@code {}} 个数：用它决定末尾那个实参算不算异常。 */
        private static int placeholderCount(final String message) {
            int count = 0;
            for (int index = 0; index + 1 < message.length(); index++) {
                boolean escaped = index > 0 && message.charAt(index - 1) == '\\';
                if (message.charAt(index) == '{' && message.charAt(index + 1) == '}' && !escaped) {
                    count++;
                    index++;
                }
            }
            return count;
        }

        /** 最后一个实参是异常就是它，否则没有——上游 {@code {}} 形式对末尾异常的识别方式。 */
        private static Throwable trailingThrowable(final Object[] arguments) {
            Object last = arguments[arguments.length - 1];
            return last instanceof Throwable throwable ? throwable : null;
        }

        /**
         * 替换 {@code {}} 占位符；{@code \{\}} 写成字面量 {@code {}}。
         *
         * <p>占位符比实参多时，多出来的占位符原样留下（上游同样不做替换）；实参比占位符多时，
         * 多出来的实参<b>不丢</b>，按上游不含的形态追加成 {@code [a, b]}——少一行信息比多一个方括号更糟。
         */
        private static String substitute(final String text, final Object[] values) {
            StringBuilder out = new StringBuilder(text.length() + 32);
            int valueIndex = 0;
            for (int index = 0; index < text.length(); index++) {
                char current = text.charAt(index);
                if (current == '\\' && index + 2 < text.length()
                        && text.charAt(index + 1) == '{' && text.charAt(index + 2) == '}') {
                    out.append("{}");
                    index += 2;
                    continue;
                }
                if (current == '{' && index + 1 < text.length() && text.charAt(index + 1) == '}') {
                    out.append(valueIndex < values.length ? String.valueOf(values[valueIndex++]) : "{}");
                    index++;
                    continue;
                }
                out.append(current);
            }
            if (valueIndex < values.length) {
                out.append(" [");
                for (int index = valueIndex; index < values.length; index++) {
                    if (index > valueIndex) {
                        out.append(", ");
                    }
                    out.append(String.valueOf(values[index]));
                }
                out.append(']');
            }
            return out.toString();
        }
    }
}
