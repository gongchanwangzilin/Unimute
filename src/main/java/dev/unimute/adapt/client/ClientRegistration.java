package dev.unimute.adapt.client;

import java.util.Locale;
import java.util.Objects;

/**
 * 一条已规范化的 Fabric 客户端侧注册。
 *
 * <p>两个可变部分分开记录：{@linkplain #point() 锚点}是注册点内的 Fabric 常量
 * （{@code CLIENT_RESOURCES} / {@code END_CLIENT_TICK} / {@code START_CLIENT_TICK}），
 * {@linkplain #listener() 监听器}是可静态描述的监听器形态（类简单名、标识符、{@code lambda/<参数个数>}、
 * {@code Owner::method}）。构造时校验锚点属于该注册点，避免出现「tick 注册挂到 CLIENT_RESOURCES」这类
 * 跨注册点的拼接。
 *
 * @param hook 注册点种类
 * @param point 规范化锚点常量，例如 {@code END_CLIENT_TICK}
 * @param listener 规范化监听器描述
 * @param sourceRef 来源引用，形如 {@code ExampleClient.java:18}
 */
public record ClientRegistration(ClientHook hook, String point, String listener, String sourceRef) {

    public ClientRegistration {
        Objects.requireNonNull(hook, "registration.hook");
        requireText(point, "registration.point");
        requireText(listener, "registration.listener");
        requireText(sourceRef, "registration.sourceRef");
        if (!hook.supportsPoint(point)) {
            throw new IllegalArgumentException(
                    "registration.point 不属于 " + hook.key() + "（允许 " + hook.points() + "）: " + point);
        }
    }

    /** 规范化描述：{@code <注册点> <锚点> <- <监听器>}。 */
    public String description() {
        return hook.key() + " " + point + " <- " + listener;
    }

    /** 小写锚点，便于生成不区分大小写的比对键；不参与描述。 */
    public String pointKey() {
        return point.toLowerCase(Locale.ROOT);
    }

    private static void requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空白");
        }
    }
}
