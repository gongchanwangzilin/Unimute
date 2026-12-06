package net.minecraftforge.common.loot;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;

/**
 * {@link RefusingCodec} 的两个方向都要有证据：拿到常量不抛（模组链接期不会因为取常量就崩），
 * 真去编解码则抛且消息里带码与缺的能力名（玩家与开发者都读得出来）。
 *
 * <p><b>为什么用反射取常量而不直接引用</b>：`com.mojang.serialization` 是 main 的 {@code compileOnly} 依赖，
 * 测试源码的编译类路径上没有它（实测报 {@code package com.mojang.serialization does not exist}）。
 * 直接写 {@code IGlobalLootModifier.DIRECT_CODEC.encodeStart(...)} 会把「测缺口」变成「测不到」。
 * 反射在这里不是回避类型，而是**在真实运行期类路径上**去碰那两个常量。
 */
class RefusingCodecTest {

    private static Object constant(String name) throws ReflectiveOperationException {
        Field field = IGlobalLootModifier.class.getField(name);
        Object value = field.get(null);
        assertNotNull(value, name + " 取常量不应抛，也不应为 null");
        return value;
    }

    @Test
    void constantsCanBeReadWithoutThrowing() throws ReflectiveOperationException {
        constant("DIRECT_CODEC");
        constant("LOOT_CONDITIONS_CODEC");
    }

    @Test
    void encodingThroughDirectCodecNamesTheMissingRegistry() throws ReflectiveOperationException {
        assertRefusal(constant("DIRECT_CODEC"), "encodeStart", "DIRECT_CODEC");
    }

    @Test
    void decodingThroughConditionsCodecNamesTheMissingRegistry() throws ReflectiveOperationException {
        assertRefusal(constant("LOOT_CONDITIONS_CODEC"), "decode", "LOOT_CONDITIONS_CODEC");
    }

    private static void assertRefusal(Object codec, String operation, String member) throws ReflectiveOperationException {
        Method method = null;
        for (Method candidate : codec.getClass().getMethods()) {
            if (!candidate.getName().equals(operation)) {
                continue;
            }
            if (candidate.getParameterCount() != 2) {
                continue;
            }
            method = candidate;
            break;
        }
        assertNotNull(method, "拒绝型 Codec 上应能取到 " + operation + "（经由 Codec 的默认实现）");

        Method target = method;
        InvocationTargetException thrown = assertThrows(InvocationTargetException.class,
                () -> target.invoke(codec, null, null));
        Throwable cause = thrown.getCause();
        assertTrue(cause instanceof UnsupportedOperationException,
                operation + " 必须抛 UnsupportedOperationException，实际=" + cause);
        String message = String.valueOf(cause.getMessage());
        assertTrue(message.contains("SHIM_MEMBER_UNIMPLEMENTED"), "消息必须带缺口码，实际=" + message);
        assertTrue(message.contains(member), "消息必须点名是哪个成员，实际=" + message);
        assertTrue(message.contains("IForgeRegistry"), "消息必须点名缺的能力，实际=" + message);
    }
}
