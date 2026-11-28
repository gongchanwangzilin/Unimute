package dev.unimute.adapt.registry;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 一条已规范化的 Fabric 注册调用。
 *
 * @param registryKey 规范化注册表键，例如 {@code minecraft:item}
 * @param identifier 规范化资源标识符，恒为 {@code namespace:path}
 * @param className 注册值的类简单名（{@code new Item(...)} 记 {@code Item}）
 * @param sourceRef 来源引用，形如 {@code ModItems.java:12}
 */
public record RegistryCall(String registryKey, String identifier, String className, String sourceRef) {

    private static final Pattern IDENTIFIER = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    public RegistryCall {
        requireText(registryKey, "registryCall.registryKey");
        requireText(identifier, "registryCall.identifier");
        requireText(className, "registryCall.className");
        requireText(sourceRef, "registryCall.sourceRef");
        if (!RegistryKind.byKey().containsKey(registryKey)) {
            throw new IllegalArgumentException("registryCall.registryKey 不在能力白名单内: " + registryKey);
        }
        if (!IDENTIFIER.matcher(identifier).matches()) {
            throw new IllegalArgumentException("registryCall.identifier 必须是小写 namespace:path: " + identifier);
        }
    }

    private static void requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空白");
        }
    }
}
