package dev.unimute.boot.ui;

/**
 * 启动阶段：与宿主 {@code host/PhaseMachine} 的阶段一一对应，界面只认这一份顺序。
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
