package dev.unimute.host.builtin;

import dev.unimute.host.HostLoaderHandle;
import dev.unimute.host.LoadReportHandle;

/**
 * 「本次加载放弃了什么」的一次性通知：标题屏第一次出现时弹一次，点「确定」之后本次启动不再出现。
 *
 * <p><b>为什么由这里决定弹不弹，而不是由标题屏的钩子直接弹。</b>判据只有一条——启动完成了
 * （标题屏出现，报告已经发布），且这一次确实有东西要交代（放弃的能力、拒掉的模组、或算不出来的制品）。
 * 把这条判据放在一个普通类里，标题屏的注入处理器就只剩一行转发，处理器里不会出现任何自己的类型引用
 * （{@code X.class} / {@code this}），也就不会撞 {@code MERGE_SELF_TYPE_REFERENCE}。
 *
 * <p><b>为什么没有东西要说时也打一行。</b>「通知页没弹」有两种完全不同的原因：有东西要说却弹不出来，
 * 和本来就没有东西要说。少了这一行，日志里两者长得一样（都是「没有通知」），
 * 而前者是缺陷、后者是正常——那正是这个仓库反复踩到的「安静地得出一个合法结论」。
 *
 * <p><b>为什么状态放在静态字段里。</b>一次启动 = 一个进程 = 一份报告，所以「弹没弹过」是进程级事实。
 * 读写它的两端（标题屏钩子、通知页的「确定」）都只经由宿主加载器实例化的类到达，拿到的是同一份静态状态；
 * 这一点与 {@code LoadReportHandle} 必须放在父包的理由不同——那个要跨两条类加载路径共享，这个不要。
 */
public final class FrontNotice {

    /** 通知页弹出来了：一行，带上横幅文案，日志里能对上屏幕标题。 */
    public static final String SHOWN = "UI_NOTICE_SHOWN";

    /** 这一次没有东西要交代，所以没弹：写明三样计数，别让「没弹」看起来像「弹不出来」。 */
    public static final String SKIPPED = "UI_NOTICE_SKIPPED";

    /** 弹不出来（宿主加载器给不了原版成员等）：带码 + 人话 + 首帧，游戏继续。 */
    public static final String OFFER_FAILED = "UI_NOTICE_OFFER_FAILED";

    /** 玩家点了「确定」（或按了 ESC）：本次启动不再弹。 */
    public static final String ACKNOWLEDGED = "UI_NOTICE_ACKNOWLEDGED";

    private static final String CLIENT = "net.minecraft.class_310";

    private static final String TITLE_SCREEN = "net.minecraft.class_442";

    private static final String CURRENT_SCREEN = "field_1755";

    /** 这一次启动已经做过决定（弹了，或者判定没有东西要说）：不再重复。 */
    private static boolean offered;

    /** 玩家已经看过并关掉了：本次启动不再弹。 */
    private static boolean acknowledged;

    private static boolean reportedNotTitle;

    private FrontNotice() {}

    /**
     * 标题屏初始化完成时调用（{@code TitleScreenHook} 的 TAIL 处理器）。
     *
     * <p>失败不打死游戏：玩家的窗口已经起来了。但必须响亮——带码一行，只报一次。
     */
    public static void offer() {
        if (offered || acknowledged) {
            return;
        }
        try {
            decide();
        } catch (RuntimeException | LinkageError failed) {
            refuseOffer(failed);
        }
    }

    /** 玩家点了「确定」：记账并打一行，之后本次启动不再弹。 */
    public static void acknowledge(LoadOutcomeModel model) {
        acknowledged = true;
        offered = true;
        System.out.println(ACKNOWLEDGED + ": " + model.buttonLabel() + "；本次启动不再弹这个通知页");
    }

    /** 真正的判断：标题屏是不是当前屏幕、有没有东西要说。 */
    private static void decide() {
        ClassLoader host = HostLoaderHandle.get();
        Object client = LoadReportScreen.invoke(
                LoadReportScreen.methodOf(LoadReportScreen.loadType(host, CLIENT), "method_1551"), null);
        Object current = LoadReportScreen.fieldOf(client, CURRENT_SCREEN);
        if (!LoadReportScreen.loadType(host, TITLE_SCREEN).isInstance(current)) {
            if (!reportedNotTitle) {
                reportedNotTitle = true;
                System.out.println(SKIPPED + ": 当前屏幕不是标题屏（"
                        + (current == null ? "null" : current.getClass().getName())
                        + "），通知页只挂在标题屏上，等它出现再弹");
            }
            return;
        }
        LoadOutcomeModel model = LoadOutcomeModel.from(LoadReportHandle.current());
        offered = true;
        int toSay = model.gaps() + model.refused() + model.unknown();
        if (toSay == 0) {
            System.out.println(SKIPPED + ": gaps=" + model.gaps() + " refused=" + model.refused()
                    + " unknown=" + model.unknown() + "（" + model.headline()
                    + "）；没有要交代的东西，不弹通知页");
            return;
        }
        System.out.println(SHOWN + ": " + model.buttonLabel() + " → 弹出一次性通知页，点「确定」后本次启动不再出现");
        LoadReportScreen.open();
    }

    /** 缺口的唯一出口：一行码 + 人话 + 首帧，然后让游戏继续。 */
    private static void refuseOffer(Throwable failed) {
        offered = true;
        StringBuilder detail = new StringBuilder(String.valueOf(failed.getMessage()));
        if (failed.getCause() != null) {
            detail.append("（原因: ").append(failed.getCause()).append('）');
        }
        StackTraceElement[] frames = failed.getStackTrace();
        if (frames.length > 0) {
            detail.append("；首帧 ").append(frames[0]);
        }
        System.out.println(OFFER_FAILED + ": " + detail + "；本次加载不再尝试弹通知页，游戏继续");
    }
}
