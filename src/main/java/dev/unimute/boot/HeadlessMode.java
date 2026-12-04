package dev.unimute.boot;

import java.awt.GraphicsEnvironment;

/**
 * 「这次启动要不要等人」：无头环境与显式 {@code --headless} 是同一件事的两种来源。
 *
 * <p>为什么需要它：失败页的设计是<b>让人读完再退</b>——那条规矩对玩家是对的，对自动化是错的。
 * 实测代价（2026-12-04 的 M1 取证）：一次带码拒绝之后进程走 {@code UNIMUTE_FAILURE page=shown wait=user}，
 * 启动窗口的 120 秒硬上限到点才收，外面看到的是 {@code BOOT_EXIT=4}（watchdog 到期），
 * 而它<b>既不是判决也不是崩溃</b>。每轮取证因此多等两分半，且退出码多出一个要与 1/3 分辨的 4。
 *
 * <p>两条来源任一为真即生效，<b>判据只有一处</b>（这个类）：
 * <ol>
 *   <li>{@link GraphicsEnvironment#isHeadless()}：真的没有屏幕（CI runner、无 X 的 Linux）；</li>
 *   <li>命令行给了 {@code --headless}：有屏幕的环境里也要跑自动化（本机跑取证就是这一种）。</li>
 * </ol>
 *
 * <p>会话里显示的<b>内容一个字都不减少</b>：有头路径把那一页画出来，无头路径把同一份数据
 * （码、结论、首帧、三份证据的路径）逐行打到 stdout。两种呈现、同一份数据，不是两套逻辑。
 *
 * <p>{@code --headless} 是我们自己的开关，<b>不进游戏参数</b>：{@link #parse} 把它摘掉之后再往下传。
 */
public final class HeadlessMode {

    /** 显式开关。写成常量是为了让「哪一处认这个字面量」只有一个答案。 */
    public static final String SWITCH = "--headless";

    private static volatile boolean requested;

    private HeadlessMode() {}

    /**
     * 摘掉 {@code --headless} 并记下这次请求。
     *
     * <p>摘掉而不是留在参数里：游戏那边不认识这个开关，把我们的运行方式当成游戏参数传下去，
     * 最好的情况是被忽略，最坏的情况是某一天它变成一个真实参数。
     */
    static String[] parse(String[] args) {
        java.util.List<String> kept = new java.util.ArrayList<>(args.length);
        boolean seen = false;
        for (String arg : args) {
            if (SWITCH.equals(arg)) {
                seen = true;
                continue;
            }
            kept.add(arg);
        }
        if (seen) {
            requested = true;
        }
        return kept.toArray(String[]::new);
    }

    /** 命令行是否明确要了 {@code --headless}。 */
    static boolean requested() {
        return requested;
    }

    /** 这次启动要不要等人：无屏幕，或者命令行明确要了。 */
    public static boolean active() {
        return requested || GraphicsEnvironment.isHeadless();
    }

    /** 这次「不等人」是谁要求的，写进日志用；判据与 {@link #active()} 同源。 */
    public static String source() {
        if (requested) {
            return SWITCH;
        }
        return GraphicsEnvironment.isHeadless() ? "isHeadless" : "interactive";
    }
}
