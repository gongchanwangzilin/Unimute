package dev.unimute.adapt.client;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 一条已规范化的 Fabric 客户端入口点声明。
 *
 * <p>Fabric 的 {@code ClientModInitializer} 只有一个方法，因此规范化后的字段是固定的：
 * 插槽 {@code CLIENT_INIT}、方法名 {@code onInitializeClient}、描述符 {@code ()V}、
 * 来源接口 {@code net.fabricmc.api.ClientModInitializer}。可变的只有入口类名与来源位置，
 * 构造时校验类名形态，避免把源码里的任意文本当成入口类。
 *
 * @param className 入口类全限定名，例如 {@code com.example.ExampleClient}
 * @param methodName 入口方法名，恒为 {@code onInitializeClient}
 * @param descriptor 入口方法描述符，恒为 {@code ()V}
 * @param sourceInterface 入口接口全限定名，恒为 {@code net.fabricmc.api.ClientModInitializer}
 * @param sourceRef 来源引用，形如 {@code ExampleClient.java:12}
 */
public record ClientEntrypoint(
        String className, String methodName, String descriptor, String sourceInterface, String sourceRef) {

    /** 我们定义的入口点插槽名（与 {@code dev.unimute.ir.UmIr.Slot.CLIENT_INIT} 同名）。 */
    public static final String SLOT = "CLIENT_INIT";

    public static final String SOURCE_INTERFACE = "net.fabricmc.api.ClientModInitializer";
    public static final String METHOD_NAME = "onInitializeClient";
    public static final String DESCRIPTOR = "()V";

    private static final Pattern CLASS_NAME =
            Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)*");

    public ClientEntrypoint {
        requireText(className, "entrypoint.className");
        if (!CLASS_NAME.matcher(className).matches()) {
            throw new IllegalArgumentException("entrypoint.className 必须是合法的全限定类名: " + className);
        }
        if (!METHOD_NAME.equals(methodName)) {
            throw new IllegalArgumentException("entrypoint.methodName 必须规范化成 " + METHOD_NAME + ": " + methodName);
        }
        if (!DESCRIPTOR.equals(descriptor)) {
            throw new IllegalArgumentException("entrypoint.descriptor 必须规范化成 " + DESCRIPTOR + ": " + descriptor);
        }
        if (!SOURCE_INTERFACE.equals(sourceInterface)) {
            throw new IllegalArgumentException(
                    "entrypoint.sourceInterface 必须规范化成 " + SOURCE_INTERFACE + ": " + sourceInterface);
        }
        requireText(sourceRef, "entrypoint.sourceRef");
    }

    /** 规范化描述：{@code CLIENT_INIT <类名>.onInitializeClient()V}。 */
    public String description() {
        return SLOT + " " + className + "." + methodName + descriptor;
    }

    private static void requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空白");
        }
    }
}
