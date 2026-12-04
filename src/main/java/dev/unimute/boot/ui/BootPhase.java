package dev.unimute.boot.ui;

/**
 * 启动阶段：界面与日志共用的那一份粗粒度顺序。
 *
 * <p><b>它不等于宿主生命周期</b>（{@code host/Phase} 是 DISCOVER → CONVERT → PREFLIGHT → PLAN → REGISTER →
 * INIT → TICK → SHUTDOWN，八段，带严格的转移表）。两者是两条轴：宿主那条管「能不能进下一段」，
 * 这一条管「玩家看到的进度文案怎么排」。差异是实体差异，不是笔误：{@code INJECT} 在这条轴上要独立成段
 * （它是玩家最关心的一步），而宿主把它算在 {@code PLAN} 与 {@code REGISTER} 之间；{@code DONE} 对应
 * 宿主已经进到 {@code TICK}；宿主的 {@code SHUTDOWN} 在这里没有对应段（启动界面那时早就关了）。
 *
 * <p>所以这张表回答的是「界面按什么顺序讲话」，不是「生命周期允许什么」——后者去查 {@code host/Phase}，
 * 别在这里加转移规则。
 *
 * <p>阶段名就是用户看到的中文文案的唯一来源：界面、日志、无头降级都从这里取，
 * 不在三处各写一遍——文案与阶段错位是「进度条走到注入却显示解析元数据」这类谜案的来源。
 */
public enum BootPhase {

    /** 清点待处理制品。 */
    ARTIFACTS("读取制品"),
    /** 读模组描述符与版本 json 的元数据。 */
    METADATA("解析元数据"),
    /** 源加载器 → UMIR。 */
    CONVERT("转换"),
    /** 映射与冲突预检。 */
    PREFLIGHT("映射与预检"),
    /** 字节码注入。 */
    INJECT("字节码注入"),
    /** 注册与事件订阅。 */
    REGISTER("注册与事件"),
    /** 入口点执行与客户端接管。 */
    ENTRYPOINT("入口点"),
    /** 主循环就绪。 */
    DONE("完成");

    private final String zhLabel;

    BootPhase(String zhLabel) {
        this.zhLabel = zhLabel;
    }

    /** 中文文案（zh_CN）。 */
    public String zhLabel() {
        return zhLabel;
    }

    /** 英文兜底文案：系统没有中文字形时用。 */
    public String enLabel() {
        return switch (this) {
            case ARTIFACTS -> "reading artifacts";
            case METADATA -> "parsing metadata";
            case CONVERT -> "converting";
            case PREFLIGHT -> "mapping and preflight";
            case INJECT -> "bytecode injection";
            case REGISTER -> "registration and events";
            case ENTRYPOINT -> "entrypoints";
            case DONE -> "ready";
        };
    }
}
