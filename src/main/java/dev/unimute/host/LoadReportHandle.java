package dev.unimute.host;

import dev.unimute.failure.LoadReport;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * 本次加载报告的句柄：接缝在起游戏之前 {@link #publish 登记来源}，标题屏的入口与落盘读的是<b>同一个对象</b>。
 *
 * <p><b>为什么需要它。</b>玩家在游戏里看到的数字，必须与 {@code unimute-report.json} 里的数字是同一份——
 * 同一个 {@link LoadReport} 对象，不是同一套算法算两遍。两条错路都试过了：
 *
 * <ul>
 *   <li><b>界面读文件</b>：报告是游戏退出之后才写的（落盘那一步在调 {@code Main} 之后），
 *       所以运行期读到的只会是上一次启动的那份；</li>
 *   <li><b>界面自己再数一遍</b>：模组清单在手边，但缺口与注入台账各有一份判据，数第二遍的那一刻
 *       就有了「界面说 0 项、文件里 3 条」的土壤。</li>
 * </ul>
 *
 * <p><b>为什么是「来源」而不是「对象」。</b>报告里的「入口点执行了几条」只有游戏跑到引导那一步才成立，
 * 而标题屏在那之后才出现。所以接缝登记的是一个<em>来源</em>；第一次有人要（界面画按钮，或者落盘）
 * 时求值一次，之后 {@link #current()} 永远返回那同一个实例——后读的一方拿到的是先读的一方的那份，
 * 不会出现两份内容相近、字段不同的报表。
 *
 * <p>未发布时 {@link #current()} 返回空，由调用方翻成界面上的 {@code UNKNOWN} 并带码
 * （{@value #UNAVAILABLE}）——不返回空报告冒充「什么都没放弃」。
 *
 * <p><b>为什么放在这个包而不是 {@code host.builtin}。</b>与 {@link HostLoaderHandle} 同一个理由：
 * {@code host.builtin} 被宿主加载器 child-first 独占定义，里面每个类都有两份；静态状态放那里，
 * 写进去的那份与读出来的那份不是同一个对象，界面就永远拿到「未发布」。
 */
public final class LoadReportHandle {

    /** 未发布时的码：界面与日志里必须出现它，而不是留白或猜一个「0 项」。 */
    public static final String UNAVAILABLE = "UI_LOAD_REPORT_UNAVAILABLE";

    /** 重复发布时的码：一次启动只有一个来源，第二次发布说明有人把两批事实混在了一起。 */
    public static final String ALREADY_PUBLISHED = "UI_LOAD_REPORT_ALREADY_PUBLISHED";

    private static Supplier<LoadReport> source;

    /** 求值一次之后的那一个对象；界面与落盘都读它，所以两边不可能各算一份。 */
    private static LoadReport resolved;

    private LoadReportHandle() {}

    /**
     * 登记本次加载报告的来源；一次启动只允许一次。来源在第一次被读时求值，之后不再求值。
     *
     * @param reportSource 按<b>当前</b>台账装配一份 {@link LoadReport} 的来源（就是写给
     *                     {@code unimute-report.json} 的那一份）
     */
    public static synchronized void publish(Supplier<LoadReport> reportSource) {
        Objects.requireNonNull(reportSource, "reportSource");
        if (source != null) {
            throw new IllegalStateException(ALREADY_PUBLISHED + ": 本次加载的报告来源已经登记过，界面与落盘必须是同一份");
        }
        source = reportSource;
    }

    /**
     * 取本次加载的报告：第一次读时求值并留住那一个实例。
     *
     * <p>求值失败（装配报表时真的抛了）直接往外抛，不折成空——把「装配坏了」显示成「算不出来」，
     * 会让一次加载器缺陷看起来像模组没声明任何东西。
     *
     * @return 报告；来源从未登记时为空
     */
    /**
     * 清掉已发布的来源与已求值的那份：一次运行结束时调用。
     *
     * <p>{@code ALREADY_PUBLISHED} 防的是「一次启动发布两次」，不是「这个进程一辈子只能发布一次」；
     * 夹具之间也要能各自发布自己的那一份。
     */
    public static synchronized void reset() {
        source = null;
        resolved = null;
    }

    public static synchronized Optional<LoadReport> current() {
        if (resolved == null && source != null) {
            resolved = Objects.requireNonNull(source.get(), "reportSource 返回了 null，报表不许缺席");
        }
        return Optional.ofNullable(resolved);
    }
}
