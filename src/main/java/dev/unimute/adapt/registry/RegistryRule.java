package dev.unimute.adapt.registry;

/**
 * 未映射注册调用的规则编号。每条未映射结果都必须能回答「哪条规则、哪个字段、什么形态」，
 * 因此规则编号与字段名一起进入 {@link UnmappedRegistryCall#message()}。
 */
public enum RegistryRule {
    /** 注册表键不是白名单里的 {@code Registries.<CONSTANT>}。 */
    REGISTRY_KEY("RC001", "registryKey"),
    /** 标识符不是可静态求值的 {@code namespace:path} 字面量。 */
    IDENTIFIER("RC002", "identifier"),
    /** 注册值不是白名单类的内联构造。 */
    VALUE("RC003", "value"),
    /** 调用本身不是三参 {@code Registry.register(...)} 形态。 */
    CALL_SHAPE("RC004", "call"),
    /** 源码无法解析为 Java 编译单元，无法审计其中任何注册调用。 */
    SOURCE_UNPARSABLE("RC005", "source"),
    /**
     * 规则表认出了这个注册形态，但我们没有对应的执行路径（理由在 {@code RegistryKind#gapReason()}）：
     * 出问题的<b>不是调用形态</b>，是这一类注册我们还没接上。
     *
     * <p>为什么必须单列：此前它与「形如注册但规则表没覆盖」共用 {@link #CALL_SHAPE}，
     * 于是开发者读到的是 {@code RC004 call [DeferredRegister.register(IEventBus)V]}——一个让他去改调用写法的字段名，
     * 而真正缺的是我们的执行路径。证据字段名指错地方，四段里「可修复指引」那一段就跟着错。
     */
    KIND("RC006", "kind");

    private final String id;
    private final String field;

    RegistryRule(String id, String field) {
        this.id = id;
        this.field = field;
    }

    public String id() {
        return id;
    }

    /** 未映射结果对应的字段名；与 {@link UnmappedRegistryCall#field()} 一致。 */
    public String field() {
        return field;
    }
}
