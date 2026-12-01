package org.apache.logging.log4j;

/**
 * upstream: log4j2 2.x {@code org.apache.logging.log4j.Level}
 *
 * <p>日志级别的取值表。为什么由我们自己提供：模组字节码里直接引用 {@code Level.DEBUG} 这类静态字段，
 * 运行期 classpath 上没有 log4j 的 jar（那是产品原则，上游 jar 只做参考数据），缺它模组在链接期就
 * {@code NoClassDefFoundError}。
 *
 * <h2>语义</h2>
 *
 * <p>取值与名字逐字照上游 2.x：{@code OFF(0)}、{@code FATAL(100)}、{@code ERROR(200)}、{@code WARN(300)}、
 * {@code INFO(400)}、{@code DEBUG(500)}、{@code TRACE(600)}、{@code ALL(Integer.MAX_VALUE)}。
 * <b>名字是公开契约</b>——模组会写 {@code Level.DEBUG}，也会写 {@code Level.getLevel("WARN")}，
 * 所以既不能改名也不能改数。
 *
 * <h2>已实现</h2>
 *
 * <ul>
 *   <li>{@code OFF/FATAL/ERROR/WARN/INFO/DEBUG/TRACE/ALL} 八个常量与 {@code intValue()}、{@code name()}；</li>
 *   <li>{@link #forName(String, int)}——未知名字按上游造一个临时级别（名字 + 调用方给的数值），
 *       这是上游的 {@code catch (IllegalStateException)} 分支，模组靠它注册自定义级别；</li>
 *   <li>{@link #getLevel(String)} 与两个 {@code toLevel} 重载——未知名字给 {@code null}（{@code getLevel}）
 *       或调用方给的兜底级别（{@code toLevel}），与上游一致；</li>
 *   <li>{@code getStandardLevel()}（上游已弃用，但会返回数值，不抛）、{@code isInRange(Level, Level)}、
 *       {@code compareTo/equals/hashCode/toString}（{@code toString()} 就是级别名，模组会拼进自己的日志）；</li>
 *   <li>反序列化：{@code readResolve()} 按名字回到常量（上游语义），所以反序列化出来的对象与
 *       {@code Level.DEBUG} 是同一个引用，{@code ==} 也成立。</li>
 * </ul>
 *
 * <h2>未实现（未声明，不返回假值）</h2>
 *
 * <ul>
 *   <li>{@code getSyslogEquivalent()}：上游已弃用的 syslog 映射，只对 syslog appender 有意义，
 *       我们没有 syslog 出口，<b>不声明</b>而不是返回 0——返回一个编造的 0 会被模组当成真值写进报表。</li>
 *   <li>本类<b>没有</b>任何抛 {@link UnsupportedOperationException} 的成员：上面这一项是「不声明」，
 *       调用它们得到的是编译错或 {@code NoSuchMethodError}（响亮），不是静默假值。</li>
 * </ul>
 *
 * <p>与 java.util.logging 的折算不在本类：{@code Level} 只表达 log4j 的取值，折算发生在
 * {@code LogManager} 里把调用转给 {@code java.util.logging.Logger} 的那一层（FATAL/ERROR→SEVERE、
 * WARN→WARNING、INFO→INFO、DEBUG→FINE、TRACE→FINER）。
 */
public final class Level implements Comparable<Level>, java.io.Serializable {

    private static final long serialVersionUID = 1L;

    /** 关闭全部输出。 */
    public static final Level OFF = new Level("OFF", 0);

    /** 致命错误：进程已无法继续。折算到 {@code java.util.logging.Level.SEVERE}。 */
    public static final Level FATAL = new Level("FATAL", 100);

    /** 错误。折算到 {@code java.util.logging.Level.SEVERE}。 */
    public static final Level ERROR = new Level("ERROR", 200);

    /** 警告。折算到 {@code java.util.logging.Level.WARNING}。 */
    public static final Level WARN = new Level("WARN", 300);

    /** 信息。折算到 {@code java.util.logging.Level.INFO}。 */
    public static final Level INFO = new Level("INFO", 400);

    /** 调试。折算到 {@code java.util.logging.Level.FINE}。 */
    public static final Level DEBUG = new Level("DEBUG", 500);

    /** 追踪。折算到 {@code java.util.logging.Level.FINER}。 */
    public static final Level TRACE = new Level("TRACE", 600);

    /** 全部输出：下限取 {@link Integer#MAX_VALUE}，与上游同值。 */
    public static final Level ALL = new Level("ALL", Integer.MAX_VALUE);

    /** 名字到常量的表。字段顺序保证常量先于本表初始化。 */
    private static final java.util.Map<String, Level> LEVELS = levelTable();

    private final String name;

    private final int intLevel;

    private Level(final String name, final int intLevel) {
        this.name = name;
        this.intLevel = intLevel;
    }

    private static java.util.Map<String, Level> levelTable() {
        java.util.Map<String, Level> table = new java.util.LinkedHashMap<>();
        for (Level level : new Level[] {OFF, FATAL, ERROR, WARN, INFO, DEBUG, TRACE, ALL}) {
            table.put(level.name, level);
        }
        return java.util.Collections.unmodifiableMap(table);
    }

    /** 数值：越大越详细，与上游同向（{@code OFF} 最小、{@code ALL} 最大）。 */
    public int intValue() {
        return intLevel;
    }

    /** 级别名，例如 {@code "DEBUG"}。 */
    public String name() {
        return name;
    }

    /** 是否落在 {@code [minLevel, maxLevel]} 的数值区间内，与上游同判据。 */
    public boolean isInRange(final Level minLevel, final Level maxLevel) {
        return intLevel >= minLevel.intLevel && intLevel <= maxLevel.intLevel;
    }

    /** 上游 {@code getStandardLevel()}（已弃用）：返回数值本身，不抛。 */
    @Deprecated
    public int getStandardLevel() {
        return intLevel;
    }

    /**
     * 按名字取级别；未知名字按上游语义造一个临时级别（名字照抄、数值取 {@code defaultLevel}）。
     *
     * <p>注意：临时级别不进 {@link #LEVELS}，所以它不等于任何常量，只能按 {@link #name()} 与
     * {@link #intValue()} 参与比较——上游也是这样。
     *
     * @param name         级别名
     * @param defaultLevel 未知名字时用的数值
     */
    public static Level forName(final String name, final int defaultLevel) {
        Level known = LEVELS.get(name);
        return known == null ? new Level(name, defaultLevel) : known;
    }

    /**
     * 按名字取已知级别。
     *
     * @return 对应常量；<b>名字未知时返回 {@code null}</b>（上游同样返回 null，这是「没有这个级别」，
     *         不是「我们没实现」；要兜底请用 {@link #toLevel(String, Level)} 或 {@link #forName(String, int)}）
     */
    public static Level getLevel(final String name) {
        return LEVELS.get(name);
    }

    /** 上游 {@code toLevel(String)}（已弃用）：等价于 {@link #getLevel(String)}，未知名字给 {@code null}。 */
    @Deprecated
    public static Level toLevel(final String name) {
        return getLevel(name);
    }

    /** 上游 {@code toLevel(String, Level)}（已弃用）：未知名字给 {@code defaultLevel}。 */
    @Deprecated
    public static Level toLevel(final String name, final Level defaultLevel) {
        return LEVELS.getOrDefault(name, defaultLevel);
    }

    /** 反序列化回到常量：{@code level == Level.DEBUG} 在反序列化之后仍然成立（上游同样如此）。 */
    private Object readResolve() {
        return forName(name, intLevel);
    }

    @Override
    public int compareTo(final Level other) {
        return Integer.compare(intLevel, other.intLevel);
    }

    @Override
    public boolean equals(final Object other) {
        if (this == other) {
            return true;
        }
        return other instanceof Level level && intLevel == level.intLevel && name.equals(level.name);
    }

    @Override
    public int hashCode() {
        return 31 * name.hashCode() + intLevel;
    }

    /** 与上游同格式：级别名。模组会把它拼进自己的日志行，改名会被玩家看到。 */
    @Override
    public String toString() {
        return name;
    }
}
