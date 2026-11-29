package dev.unimute.boot.ui;

import java.util.Optional;

/**
 * 启动界面上那七个真实阶段，以及每个阶段的<b>证据</b>。
 *
 * <p>上一版界面直接拿宿主内部的阶段枚举当进度，并且用「已处理 1 / 共 1」这种自己算出来的数——
 * 于是主类抛异常时窗口仍在显示「入口点 / 全部完成」，用户看到的是一个不存在的成功状态。
 * 这一版的规矩是：<b>阶段只推进到拿得出证据的那一格</b>，没有证据的格子停在待办，计数就是真实推进数。
 *
 * <p>证据分两种，都来自本次启动<b>新增</b>的内容：
 * <ul>
 *   <li>{@link #stdoutMarker()}：宿主自己在同一个进程里打到 stdout 的行（接缝的台账）；</li>
 *   <li>{@link #logMarker()}：客户端自己写进 {@code logs/latest.log} 的行。</li>
 * </ul>
 *
 * <p>顺序按真实发生次序排：接缝先建类表、再注入、再延迟入口点，然后才进游戏主类。
 */
public enum SplashStep {

    /** 我们解析启动器给的命令行。 */
    ARGUMENTS("读取启动参数", "reading launch arguments", "", ""),
    /** 宿主读完客户端字节与库字节，建出注入用的类表。 */
    CLASS_TABLE("读取库与类表", "reading libraries and class table", "injection-class-table", ""),
    /** 字节码改写落地。 */
    INJECT("字节码注入", "bytecode injection", "injection applied=", ""),
    /** 入口点不在注入前跑，推迟到客户端引导完成之后。 */
    ENTRYPOINT("入口点延迟", "deferred entrypoints", "entrypoints deferred", ""),
    /** 客户端主类开始执行：它一开始就会写日志。 */
    GAME_MAIN("主类执行", "running the game main", "", "Datafixer Bootstrap"),
    /** 客户端实例建好：原版在这一步设置用户名。 */
    IGNITION("引导点火", "bootstrapping the client", "", "Setting user:"),
    /** 窗口与主循环就绪：GL 后端建完才有这一行。 */
    WINDOW("进入窗口", "client window", "", "Backend library");

    private final String zhLabel;
    private final String enLabel;
    private final String stdoutMarker;
    private final String logMarker;

    SplashStep(String zhLabel, String enLabel, String stdoutMarker, String logMarker) {
        this.zhLabel = zhLabel;
        this.enLabel = enLabel;
        this.stdoutMarker = stdoutMarker;
        this.logMarker = logMarker;
    }

    /** 中文文案（zh_CN）。 */
    public String zhLabel() {
        return zhLabel;
    }

    /** 英文兜底文案：系统没有中文字形时用。 */
    public String enLabel() {
        return enLabel;
    }

    /** 判这一格推进的证据：宿主 stdout 行；空串表示这一格不看 stdout。 */
    public Optional<String> stdoutMarker() {
        return stdoutMarker.isEmpty() ? Optional.empty() : Optional.of(stdoutMarker);
    }

    /** 判这一格推进的证据：客户端日志行；空串表示这一格不看客户端日志。 */
    public Optional<String> logMarker() {
        return logMarker.isEmpty() ? Optional.empty() : Optional.of(logMarker);
    }

    /** 阶段总数：界面上的分母就是它，不再是调用方随手传的数。 */
    public static int count() {
        return values().length;
    }
}
