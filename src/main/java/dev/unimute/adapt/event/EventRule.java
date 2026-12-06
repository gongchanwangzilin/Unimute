package dev.unimute.adapt.event;

/**
 * 未映射事件订阅的规则编号。每条未映射结果都必须能回答「哪条规则、哪个字段、什么形态」，
 * 因此规则编号与字段名一起进入 {@link UnmappedEventSubscription#message()}。
 */
public enum EventRule {
    /** 事件常量不是白名单里的 {@code ServerLifecycleEvents.<CONSTANT>} / {@code PlayerEvents.<CONSTANT>}。 */
    EVENT_TYPE("EV001", "eventType"),
    /** 调用本身不是单参 {@code <EVENT>.register(callback)} 形态。 */
    CALL_SHAPE("EV002", "call"),
    /** 回调既不是 lambda，也不是没有构造实参的匿名类。 */
    CALLBACK("EV003", "callback"),
    /** 回调的形参个数或匿名类实现的方法与事件要求的回调方法不符。 */
    CALLBACK_METHOD("EV004", "callbackMethod"),
    /** 源码无法解析为 Java 编译单元，无法审计其中任何事件订阅。 */
    SOURCE_UNPARSABLE("EV005", "source"),
    /**
     * 事件类型本身是我们按裁定不接管、永不派发的那几类（原版渲染外观定制）：出问题的<b>不是回调方法</b>，
     * 是这一类事件我们不派发。
     *
     * <p>为什么必须单列：此前它借用 {@link #CALLBACK_METHOD}，于是一条「我们按裁定不接管原版渲染」
     * 的记录看起来像「模组的回调方法写错了」。两条归因相反，字段名必须说清是哪一条。
     */
    UNDISPATCHED("EV006", "eventType");

    private final String id;
    private final String field;

    EventRule(String id, String field) {
        this.id = id;
        this.field = field;
    }

    public String id() {
        return id;
    }

    /** 未映射结果对应的字段名；与 {@link UnmappedEventSubscription#field()} 一致。 */
    public String field() {
        return field;
    }
}
