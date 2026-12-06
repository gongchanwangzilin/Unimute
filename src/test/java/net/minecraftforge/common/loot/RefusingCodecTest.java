package net.minecraftforge.common.loot;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.serialization.Codec;

import org.junit.jupiter.api.Test;

/**
 * {@link RefusingCodec} 的两个方向都要有证据：拿到常量不抛（模组链接期不会因为取常量就崩），
 * 真去编解码则抛且消息里带码与缺的能力名（玩家与开发者都读得出来）。
 *
 * <p>一条从没跑过的判据等于没有检查，所以这里不把缺口退化成 javadoc：测试侧 classpath 由
 * {@code build.gradle} 的 {@code testImplementation files('libs/datafixerupper-6.0.8.jar')} 提供，
 * 产品侧的 {@code compileOnly} 一行未动。
 */
class RefusingCodecTest {

    @Test
    void constantsCanBeReadWithoutThrowing() {
        assertNotNull(IGlobalLootModifier.DIRECT_CODEC, "DIRECT_CODEC 取常量不应抛，也不应为 null");
        assertNotNull(IGlobalLootModifier.LOOT_CONDITIONS_CODEC, "LOOT_CONDITIONS_CODEC 取常量不应抛，也不应为 null");
    }

    @Test
    void encodingThroughDirectCodecNamesTheMissingRegistry() {
        assertRefusal(IGlobalLootModifier.DIRECT_CODEC, "DIRECT_CODEC");
    }

    @Test
    void decodingThroughConditionsCodecNamesTheMissingRegistry() {
        assertRefusal(IGlobalLootModifier.LOOT_CONDITIONS_CODEC, "LOOT_CONDITIONS_CODEC");
    }

    private static void assertRefusal(Codec<?> codec, String member) {
        UnsupportedOperationException encode = assertThrows(UnsupportedOperationException.class,
                () -> encodeWithRaw(codec));
        assertMessage(encode, "encode", member);
        UnsupportedOperationException decode = assertThrows(UnsupportedOperationException.class,
                () -> decodeWithRaw(codec));
        assertMessage(decode, "decode", member);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static Object encodeWithRaw(Codec<?> codec) {
        return ((Codec) codec).encodeStart(null, null);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static Object decodeWithRaw(Codec<?> codec) {
        return ((Codec) codec).decode(null, null);
    }

    private static void assertMessage(UnsupportedOperationException thrown, String operation, String member) {
        String message = String.valueOf(thrown.getMessage());
        assertTrue(message.contains("SHIM_MEMBER_UNIMPLEMENTED"), operation + " 消息必须带缺口码，实际=" + message);
        assertTrue(message.contains(member), operation + " 消息必须点名是哪个成员，实际=" + message);
        assertTrue(message.contains("IForgeRegistry"), operation + " 消息必须点名缺的能力，实际=" + message);
    }
}
