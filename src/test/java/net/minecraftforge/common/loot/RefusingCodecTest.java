package net.minecraftforge.common.loot;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.serialization.Codec;

import org.junit.jupiter.api.Test;

/**
 * {@link RefusingCodec} 的两个方向都要有证据：拿到常量不抛（模组链接期不会因为取常量就崩），
 * 真去编解码则抛且消息里带码与缺的能力名（玩家与开发者都读得出来）。
 */
class RefusingCodecTest {

    @Test
    void constantsCanBeReadWithoutThrowing() {
        assertNotNull(IGlobalLootModifier.DIRECT_CODEC, "DIRECT_CODEC 取常量不应抛，也不应为 null");
        assertNotNull(IGlobalLootModifier.LOOT_CONDITIONS_CODEC, "LOOT_CONDITIONS_CODEC 取常量不应抛，也不应为 null");
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void encodingThroughDirectCodecNamesTheMissingRegistry() {
        Codec raw = IGlobalLootModifier.DIRECT_CODEC;
        UnsupportedOperationException thrown =
                assertThrows(UnsupportedOperationException.class, () -> raw.encodeStart(null, null));
        String message = String.valueOf(thrown.getMessage());
        assertTrue(message.contains("SHIM_MEMBER_UNIMPLEMENTED"), "消息必须带缺口码，实际=" + message);
        assertTrue(message.contains("DIRECT_CODEC"), "消息必须点名是哪个成员，实际=" + message);
        assertTrue(message.contains("IForgeRegistry"), "消息必须点名缺的能力，实际=" + message);
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void decodingThroughConditionsCodecNamesTheMissingRegistry() {
        Codec raw = IGlobalLootModifier.LOOT_CONDITIONS_CODEC;
        UnsupportedOperationException thrown =
                assertThrows(UnsupportedOperationException.class, () -> raw.decode(null, null));
        String message = String.valueOf(thrown.getMessage());
        assertTrue(message.contains("SHIM_MEMBER_UNIMPLEMENTED"), "消息必须带缺口码，实际=" + message);
        assertTrue(message.contains("LOOT_CONDITIONS_CODEC"), "消息必须点名是哪个成员，实际=" + message);
    }
}
