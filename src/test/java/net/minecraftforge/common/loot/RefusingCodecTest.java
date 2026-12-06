package net.minecraftforge.common.loot;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;

/**
 * {@link RefusingCodec} 的两个方向都要有证据：拿到常量不抛（模组链接期不会因为取常量就崩），
 * 真去编解码则抛且消息里带码与缺的能力名（玩家与开发者都读得出来）。
 *
 * <p><b>为什么全程反射、不写任何泛型实参</b>：`IGlobalLootModifier.LOOT_CONDITIONS_CODEC` 的类型是
 * {@code Codec<class_5341[]>}，那是原版类型；原版 jar 在测试侧 classpath 上不存在（main 侧是 `compileOnly`），
 * 直接引用会在编译期报 `cannot access class_5341`。反射只解析 {@code com.mojang.serialization.Codec}，
 * 而它已由 `build.gradle` 的 `testImplementation files('libs/datafixerupper-6.0.8.jar')` 提供。
 */
class RefusingCodecTest {

    private static final String MODIFIER = "net.minecraftforge.common.loot.IGlobalLootModifier";

    private static final String GAP_CODE = "SHIM_MEMBER_UNIMPLEMENTED";

    @Test
    void constantsCanBeReadWithoutThrowing() throws ReflectiveOperationException {
        assertNotNull(constant("DIRECT_CODEC"), "DIRECT_CODEC 取常量不应抛，也不应为 null");
        assertNotNull(constant("LOOT_CONDITIONS_CODEC"), "LOOT_CONDITIONS_CODEC 取常量不应抛，也不应为 null");
    }

    @Test
    void encodingThroughDirectCodecNamesTheMissingRegistry() throws ReflectiveOperationException {
        assertRefusal("DIRECT_CODEC", "encodeStart");
    }

    @Test
    void decodingThroughConditionsCodecNamesTheMissingRegistry() throws ReflectiveOperationException {
        assertRefusal("LOOT_CONDITIONS_CODEC", "decode");
    }

    private static Object constant(String name) throws ReflectiveOperationException {
        Class<?> owner = Class.forName(MODIFIER);
        Field field = owner.getField(name);
        return field.get(null);
    }

    private static void assertRefusal(String constantName, String operation) throws ReflectiveOperationException {
        Object codec = constant(constantName);
        Class<?> dynamicOps = Class.forName("com.mojang.serialization.DynamicOps");
        Method method = codec.getClass().getMethod(operation, dynamicOps, Object.class);
        assertNotNull(method, "拒绝型 Codec 上应有 " + operation + "（Codec 的默认实现）");
        // encodeStart 的默认实现会先碰 ops（ops.empty()/withLifecycle）：传 null 会在到我们这里之前就 NPE，
        // 那测的就不是缺口而是空指针。用真实的 JsonOps.INSTANCE。
        Object ops = Class.forName("com.mojang.serialization.JsonOps").getField("INSTANCE").get(null);

        InvocationTargetException thrown = assertThrows(InvocationTargetException.class,
                () -> method.invoke(codec, ops, null),
                operation + " 必须抛，实际没抛——拒绝型 codec 若静默返回就等于放行");
        Throwable cause = thrown.getCause();
        if (!(cause instanceof UnsupportedOperationException)) {
            fail(operation + " 必须抛 UnsupportedOperationException，实际=" + cause);
        }
        String message = String.valueOf(cause.getMessage());
        assertTrue(message.contains(GAP_CODE), operation + " 消息必须带缺口码，实际=" + message);
        assertTrue(message.contains(constantName), operation + " 消息必须点名是哪个成员，实际=" + message);
        assertTrue(message.contains("IForgeRegistry"), operation + " 消息必须点名缺的能力，实际=" + message);
    }
}
