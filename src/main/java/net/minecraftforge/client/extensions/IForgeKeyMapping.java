package net.minecraftforge.client.extensions;

import net.minecraft.class_304;
import net.minecraft.class_3675;
import net.minecraftforge.client.settings.IKeyConflictContext;
import net.minecraftforge.client.settings.KeyModifier;

/**
 * {@code KeyMapping} 的扩展接口（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.extensions.IForgeKeyMapping}）。
 *
 * <p><b>用途</b>：这几个成员就是 Forge 加到原版 {@code class_304} 上的那一族
 * （{@code getKey}/{@code getKeyModifier}/{@code getKeyConflictContext}/{@code isActiveAndMatches}…）。
 * 我们宿主里 {@code class_304} 没有它们，所以模组要拿到这些能力，只能通过本接口的 {@code instanceof}。
 *
 * <p>上游原文（{@code forge-1.20.1-47.4.28-sources.jar}）逐条照抄：
 * {@code isActiveAndMatches} = 「不是 UNKNOWN_KEY 且等于 getKey() 且上下文生效且修饰键生效」；
 * {@code setToDefault} = {@code setKeyModifierAndCode(getDefaultKeyModifier(), getDefaultKey())}；
 * {@code isConflictContextAndModifierActive} = 「上下文生效且修饰键生效」。
 *
 * <p><b>{@code hasKeyModifierConflict} 未实现（抛）</b>：它要读**另一个** {@code KeyMapping} 的
 * {@code getKeyConflictContext()}/{@code getKeyModifier()}，而那两个方法同样只存在于本接口上；
 * 我们的 {@code class_304} 不实现本接口，所以 {@code (IForgeKeyMapping) other} 会 {@code ClassCastException}。
 * 这里选择带码抛而不是「当作不冲突」——后者会让两个绑定同时抢一个键而无人知晓。
 */
public interface IForgeKeyMapping {

    class_3675.class_306 getKey();

    default boolean isActiveAndMatches(class_3675.class_306 keyCode) {
        return keyCode != class_3675.field_16237
                && keyCode.equals(getKey())
                && getKeyConflictContext().isActive()
                && getKeyModifier().isActive(getKeyConflictContext());
    }

    default void setToDefault() {
        setKeyModifierAndCode(getDefaultKeyModifier(), ((class_304) this).method_1429());
    }

    void setKeyConflictContext(IKeyConflictContext keyConflictContext);

    IKeyConflictContext getKeyConflictContext();

    KeyModifier getDefaultKeyModifier();

    KeyModifier getKeyModifier();

    void setKeyModifierAndCode(KeyModifier keyModifier, class_3675.class_306 keyCode);

    default boolean isConflictContextAndModifierActive() {
        return getKeyConflictContext().isActive() && getKeyModifier().isActive(getKeyConflictContext());
    }

    /**
     * 上游：两边上下文互相冲突、且一方的修饰键匹配另一方的键码时算冲突。
     *
     * @throws UnsupportedOperationException 读不到另一个绑定的上下文/修饰键（见类注释）
     */
    default boolean hasKeyModifierConflict(class_304 other) {
        throw new UnsupportedOperationException(
                "CLIENT_EXTENSION_UNIMPLEMENTED: IForgeKeyMapping#hasKeyModifierConflict —— 需要读 "
                        + other.getClass().getName() + " 的 getKeyConflictContext()/getKeyModifier()，"
                        + "而 class_304 不实现本接口（不能强转），也不拿「不冲突」冒充结论");
    }
}
