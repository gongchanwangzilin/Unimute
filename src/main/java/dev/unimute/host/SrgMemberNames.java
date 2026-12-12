package dev.unimute.host;

import java.util.Optional;

/**
 * 反射垫片唯一的查表口：<b>SRG 成员名 / 官方类名 → 本次运行的中介名</b>。
 *
 * <h2>为什么需要它</h2>
 *
 * <p>模组用 {@code ObfuscationReflectionHelper.findField(clazz, "f_79109_")} 这类写法拿成员：名字是
 * <b>字符串常量</b>，{@link ModByteProjection} 的字节投影只看类型位置，改不到它（那是注解参数与反射入参，
 * 按设计不动）。于是运行期类里那个成员叫 {@code field_44794}，而模组问的是 {@code f_79109_}——
 * 中间这一跳必须由我们补，否则模组拿到的是 {@code NoSuchFieldException}，而报错文本指向它自己。
 *
 * <h2>三态而不是两态</h2>
 *
 * <p>「表里没有这一条」与「这次启动根本没有表」是两件事，它们对应两种修复：前者是表漏了，后者是命令行没给
 * 映射表。两者都返回空，但调用方必须能分清——所以这里给 {@link #tables()} 一行原文，让抛出的异常能带上
 * 「我们查了哪张表」。
 */
public final class SrgMemberNames {

    private SrgMemberNames() {
    }

    /** SRG 方法名（{@code m_12345_}）→ 中介名；表里没有或这次启动没有表都给空。 */
    public static Optional<String> method(String srgName) {
        return ModByteProjection.srgBridge().flatMap(bridge -> {
            String mapped = bridge.methodName(srgName);
            return mapped.isEmpty() ? Optional.empty() : Optional.of(mapped);
        });
    }

    /** SRG 字段名（{@code f_12345_}）→ 中介名；同上。 */
    public static Optional<String> field(String srgName) {
        return ModByteProjection.srgBridge().flatMap(bridge -> {
            String mapped = bridge.fieldName(srgName);
            return mapped.isEmpty() ? Optional.empty() : Optional.of(mapped);
        });
    }

    /** 官方名（mojmap 内部名，如 {@code net/minecraft/world/level/storage/loot/LootTable}）→ 中介名。 */
    public static Optional<String> className(String officialInternalName) {
        return ModByteProjection.srgBridge().flatMap(bridge -> bridge.intermediaryClassOf(officialInternalName));
    }

    /**
     * 这个名字是不是 SRG 成员名的形状（{@code f_12345_} / {@code m_12345_}）。
     *
     * <p>只有形状对才去查表：把任意字符串当成员名改写的后果比不改更糟（普通字符串常量会被改坏）。
     * 形状判据全仓只有这一处，消费方（反射助手、字符串投影）都调它。
     */
    public static boolean looksLikeSrgMember(String name) {
        return name != null && name.length() > 4
                && (name.charAt(0) == 'f' || name.charAt(0) == 'm') && name.charAt(1) == '_';
    }

    /**
     * 本次启动的映射表状态，只用来写进异常与自证行。
     *
     * <p>零张表时返回 {@code absent}：「查不到」与「没得查」在报表里必须是两个值，否则表没加载会被读成
     * 「这个名字不存在」。
     */
    public static String tables() {
        return ModByteProjection.srgBridge()
                .map(bridge -> "present(" + bridge.tables().size() + ")")
                .orElse("absent");
    }
}
