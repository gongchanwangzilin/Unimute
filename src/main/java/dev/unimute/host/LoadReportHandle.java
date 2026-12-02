package dev.unimute.host;

import dev.unimute.failure.HostCodes;
import dev.unimute.failure.LoadReport;
import java.nio.file.Path;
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
 * （{@link HostCodes#UI_LOAD_REPORT_UNAVAILABLE}）——不返回空报告冒充「什么都没放弃」。
 *
 * <p><b>为什么放在这个包而不是 {@code host.builtin}。</b>与 {@link HostLoaderHandle} 同一个理由：
 * {@code host.builtin} 被宿主加载器 child-first 独占定义，里面每个类都有两份；静态状态放那里，
 * 写进去的那份与读出来的那份不是同一个对象，界面就永远拿到「未发布」。
 */
public final class LoadReportHandle {

    /** 重复发布时的码：一次启动只有一个来源，第二次发布说明有人把两批事实混在了一起。 */
    public static final String ALREADY_PUBLISHED = "UI_LOAD_REPORT_ALREADY_PUBLISHED";

    private static Supplier<LoadReport> source;

    /** 求值一次之后的那一个对象；界面与落盘都读它，所以两边不可能各算一份。 */
    private static LoadReport resolved;

    /** 逐件判决行只打一遍：它们是只读事实，重复打只会把真正那一条淹掉。 */
    private static boolean verdictsReported;

    /** 本次启动的禁用清单路径（{@code mods/unimute-disabled/<stamp>/manifest.json}）；没有禁用过就是空。 */
    private static volatile Path disabledManifest;

    private LoadReportHandle() {}

    /**
     * 登记本次启动的禁用清单路径。
     *
     * <p>为什么由启动侧登记、界面只读：模组屏自己不解析游戏目录（它连 {@code mods} 根都没有），
     * 而启动侧在装配前就算出了那个根。**界面再自己找一次目录**，就会出现「屏幕说没禁用、
     * 文件确实移走了」这种两边都自洽的错。
     *
     * @param manifest 清单路径；没有禁用过传 {@code Optional.empty()}（不传 null）
     */
    public static synchronized void publishDisabledManifest(Optional<Path> manifest) {
        Objects.requireNonNull(manifest, "manifest（没有禁用过就传 Optional.empty()，不传 null）");
        disabledManifest = manifest.orElse(null);
    }

    /** 见 {@link #publishDisabledManifest}。 */
    public static Optional<Path> disabledManifest() {
        return Optional.ofNullable(disabledManifest);
    }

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
     * 开始新的一次启动：把上一次留下的来源、已求值的那一份、逐件判决行与禁用清单全部清掉。
     *
     * <p><b>这是产品行为，不是测试后门。</b>宿主要支持同一进程里再次启动（启动器重开、沙盒重跑、
     * 一次探针在同一 JVM 里跑多件制品）。上一次留下的 {@link #current()} 会被第二次启动当成自己的报告读出来——
     * {@link #publish} 的 {@code ALREADY_PUBLISHED} 只挡住「一次启动发布两次」，挡不住「上一次的残留」。
     *
     * <p>两个启动入口（{@code LoaderMain.run} 与 {@code HostLauncher.launch}）都在动手之前调一次，
     * 所以「每次启动从干净状态开始」是一条产品不变式，而不是靠调用方记得收尾。
     */
    public static synchronized void startNewSession() {
        source = null;
        resolved = null;
        verdictsReported = false;
        disabledManifest = null;
    }

    /**
     * 同 {@link #startNewSession()}：名字保留给「一次运行结束」那一侧的既有调用点。
     *
     * <p>两处清的是同一份状态，所以只留一个实现——写成两份的那天，「结束清一半、开始清另一半」
     * 会让第二次启动读到一半的上一次。
     */
    public static synchronized void reset() {
        startNewSession();
    }

    /**
     * 取本次加载的报告：第一次读时求值并留住那一个实例。
     *
     * <p>求值失败（装配报表时真的抛了）直接往外抛，不折成空——把「装配坏了」显示成「算不出来」，
     * 会让一次加载器缺陷看起来像模组没声明任何东西。
     *
     * @return 报告；来源从未登记时为空
     */
    public static synchronized Optional<LoadReport> current() {
        if (resolved == null && source != null) {
            resolved = Objects.requireNonNull(source.get(), "reportSource 返回了 null，报表不许缺席");
            reportVerdicts(resolved);
        }
        return Optional.ofNullable(resolved);
    }

    /**
     * 逐件判决行：{@code unimute report verdict artifact=<jar> verdict=<...> gaps=<n>}。
     *
     * <p>为什么要打到日志里：审查员跑语料时只看得到件级 {@code PASS}/{@code REFUSED}，
     * 而「被接受」不等于「进了运行期」；没有这一行，逐件落地程度就只能靠推。
     * 这也是玩家问「这个模组到底生效没有」时我们唯一答得上来的东西。
     *
     * <p>{@code gaps} 与界面上同一个数：判据在 {@link #lost} 一处，不在本方法里另算一遍。
     */
    private static void reportVerdicts(LoadReport report) {
        if (verdictsReported) {
            return;
        }
        verdictsReported = true;
        for (LoadReport.Artifact artifact : report.artifacts()) {
            int gaps = 0;
            for (LoadReport.Detail detail : artifact.details()) {
                if (lost(detail) && detail.kind() != LoadReport.Kind.ARTIFACT) {
                    gaps++;
                }
            }
            System.out.println("unimute report verdict artifact=" + artifact.name()
                    + " verdict=" + artifact.verdict() + " gaps=" + gaps);
        }
    }

    /**
     * 这一条明细是不是一笔损失（声明了但没真正生效）。
     *
     * <p>唯一判据：界面上的「放弃 N 项」、报表里的 {@code gaps} 、以及
     * {@code LoadOutcomeModel} 的逐行缺口全部走这一处。两处各写一份就会出现「界面说 0 项、
     * 文件里 3 条」而谁都没错的情形。
     *
     * @param detail 一条明细；{@code LOCATED}/{@code SKIPPED}/{@code UNKNOWN} 与负例同属「没落地」
     */
    public static boolean lost(LoadReport.Detail detail) {
        Objects.requireNonNull(detail, "detail");
        return detail.status().negative()
                || detail.status() == LoadReport.StepStatus.LOCATED
                || detail.status() == LoadReport.StepStatus.SKIPPED
                || detail.status() == LoadReport.StepStatus.UNKNOWN;
    }
}
