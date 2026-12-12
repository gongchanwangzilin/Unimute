package dev.unimute.plan;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 一条注册事实：**某个装载单元声称要往某张注册表里放 {@code namespace:path}**。
 *
 * <p>它是计划期唯一性的输入，不是判决：形状与 {@code RegistrationIntent}（已删，见
 * {@code docs/known-gaps.md} 第八节）同一个身份
 * （{@code registryKey} + {@code identifier}），但少了「值是什么」——计划期只关心「同一格被几个单元抢」，
 * 值长什么样是注册落地那一步的事。{@code sourceRef} 是可复查的来处（类#成员或声明指针），
 * 台账里每条合并/拒绝都必须带着它，否则读台账的人只知道「撞了」，不知道撞的是哪两行。
 *
 * @param unitId      声称它的装载单元标识（与 {@link UnitCode#unitId()} 同一套取值）
 * @param registryKey 注册表键，形如 {@code minecraft:block}
 * @param identifier  注册项 id，形如 {@code namespace:path}
 * @param sourceRef   这条事实的来处（给人复查用，可为空串以外的任意可读文本）
 */
public record RegistrationFact(String unitId, String registryKey, String identifier, String sourceRef) {

    /** 与语义层同一条形态规则：小写 namespace:path。两处各写一份会分叉，这里只写一次。 */
    private static final Pattern QUALIFIED = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    public RegistrationFact {
        requireText(unitId, "registrationFact.unitId");
        requireText(registryKey, "registrationFact.registryKey");
        requireText(identifier, "registrationFact.identifier");
        requireText(sourceRef, "registrationFact.sourceRef");
        if (!QUALIFIED.matcher(registryKey).matches()) {
            throw new IllegalArgumentException("registrationFact.registryKey 必须是 namespace:path: " + registryKey);
        }
        if (!QUALIFIED.matcher(identifier).matches()) {
            throw new IllegalArgumentException("registrationFact.identifier 必须是 namespace:path: " + identifier);
        }
    }

    /** 「同一格」的键：注册表 + 注册项 id。台账与判重都用它，不许一处拼字符串、一处用 record 相等。 */
    public String slot() {
        return registryKey + "#" + identifier;
    }

    private static void requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " 不得为空");
        }
    }
}
