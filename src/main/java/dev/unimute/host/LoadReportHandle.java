package dev.unimute.host;

import dev.unimute.failure.LoadReport;
import java.util.Objects;
import java.util.Optional;

/**
 * 本次加载报告的一次性句柄：接缝在起游戏之前 {@link #publish 发布}，标题屏的入口在游戏运行期 {@link #current 读}。
 *
 * <p><b>为什么是句柄，而不是让界面去读文件或再算一遍。</b>玩家在游戏里看到的数字，必须与
 * {@code unimute-report.json} 里的数字是同一份——同一个 {@link LoadReport} 对象，不是同一套算法。
 * 报告文件是在游戏退出之后才写的（{@code HostLauncher} 落盘的那一步在 {@code Main} 返回之后），
 * 所以运行期的界面读文件只会读到上一次启动的那份；界面自己拿模组清单再数一遍，则立刻会出现
 * 「界面说 0 项、文件里 3 条」。两条都不行，于是只剩「把那个对象本身递过去」。
 *
 * <p><b>为什么放在这个包而不是 {@code host.builtin}。</b>与 {@link HostLoaderHandle} 同一个理由：
 * {@code host.builtin} 被宿主加载器 child-first 独占定义，里面每一个类都有两份；静态状态放那里，
 * 写进去的那份与读出来的那份不是同一个对象，界面就永远拿到「未发布」。本包由应用加载器定义，
 * {@code LoadReport} 也只有一份，所以两边看到的是同一个值。
 *
 * <p>未发布时 {@link #current()} 返回空，由调用方翻成界面上的 {@code UNKNOWN} 并带码
 * （{@value #UNAVAILABLE}）——不返回空报告冒充「什么都没放弃」。
 */
public final class LoadReportHandle {

    /** 未发布时的码：界面与日志里必须出现它，而不是留白或猜一个「0 项」。 */
    public static final String UNAVAILABLE = "UI_LOAD_REPORT_UNAVAILABLE";

    /** 重复发布时的码：一次启动只有一份报告，第二次发布说明有人把两批事实混在了一起。 */
    public static final String ALREADY_PUBLISHED = "UI_LOAD_REPORT_ALREADY_PUBLISHED";

    private static LoadReport published;

    private LoadReportHandle() {}

    /**
     * 登记本次加载的报告；一次启动只允许一次。
     *
     * @param report 本次加载的报表对象（就是写给 {@code unimute-report.json} 的那一个）
     */
    public static synchronized void publish(LoadReport report) {
        Objects.requireNonNull(report, "report");
        if (published != null) {
            throw new IllegalStateException(ALREADY_PUBLISHED + ": 本次加载的报告已经发布过，界面读到的必须是那一份");
        }
        published = report;
    }

    /** 取本次加载的报告；未发布时为空（调用方据此显示 UNKNOWN，不许当成交付了 0 项）。 */
    public static synchronized Optional<LoadReport> current() {
        return Optional.ofNullable(published);
    }
}
