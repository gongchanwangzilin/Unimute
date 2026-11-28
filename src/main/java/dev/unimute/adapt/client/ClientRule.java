package dev.unimute.adapt.client;

/**
 * 未映射客户端声明的规则编号。每条未映射结果都必须能回答「哪条规则、哪个字段、什么形态」，
 * 因此规则编号与字段名一起进入 {@link UnmappedClientDeclaration#message()}。
 */
public enum ClientRule {
    /** {@code ClientModInitializer} 入口类不满足规范化前提（嵌套类、抽象类、接口、缺少入口方法）。 */
    ENTRYPOINT("CR001", "entrypoint"),
    /** 注册点不是白名单里的客户端 API（{@code ResourceManagerHelper} / {@code ClientTickEvents}）。 */
    HOOK("CR002", "hook"),
    /** 注册点锚点（资源类型 / tick 阶段）不在白名单内。 */
    POINT("CR003", "point"),
    /** 监听器不是可静态描述的形态（内联构造 / 标识符 / lambda / 方法引用）。 */
    LISTENER("CR004", "listener"),
    /** 模型声明不是简单模型（只允许 {@code parent} 与字符串 {@code textures}）。 */
    MODEL("CR005", "model"),
    /** 注册调用的实参个数与白名单形态不符。 */
    CALL_SHAPE("CR006", "call"),
    /** 源码或模型 JSON 无法解析，无法审计其中任何声明。 */
    SOURCE_UNPARSABLE("CR007", "source");

    private final String id;
    private final String field;

    ClientRule(String id, String field) {
        this.id = id;
        this.field = field;
    }

    public String id() {
        return id;
    }

    /** 未映射结果对应的字段名；与 {@link UnmappedClientDeclaration#field()} 一致。 */
    public String field() {
        return field;
    }
}
