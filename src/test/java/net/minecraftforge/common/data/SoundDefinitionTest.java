package net.minecraftforge.common.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import net.minecraft.class_2960;

import org.junit.jupiter.api.Test;

/**
 * {@code SoundDefinition} 的构造链与序列化（对标 Forge 47.4.28）。
 *
 * <p>判据全部取自上游字节码：短形式（裸字符串）只在「类型 SOUND + 音量/音高/权重都是 1 + 不 stream +
 * 减衰距离 16 + 不 preload」时使用；对象形式<b>只写偏离默认值的键</b>；
 * 没有任何声音的定义在序列化时必须抛（上游原话 {@code "Unable to serialize a sound definition that has no sounds!"}）。
 *
 * <p>这个类在模组数据生成阶段被构造（`sounds.json` 的那份来源），所以缺它 = 入口点当场
 * {@code NoClassDefFoundError}；而「默认值也写进 JSON」是<b>静默错</b>——它把默认值钉死，模组以后改默认就改不动。
 */
class SoundDefinitionTest {

    /** 只走原版公开的单参构造器：双参 `(String, String)` 是 Forge 补丁面加的，测试编译视图里没有。 */
    private static class_2960 id(String namespace, String path) {
        return new class_2960(namespace + ":" + path);
    }

    @Test
    void definitionStartsWithNoSoundsAndChainsOnTheSameInstance() {
        SoundDefinition definition = SoundDefinition.definition();
        assertNotNull(definition);
        assertSame(definition, definition.replace(true));
        assertSame(definition, definition.subtitle("subtitles.example.sound"));
        assertSame(definition, definition.with(SoundDefinition.Sound.sound(id("example", "a"), SoundDefinition.SoundType.SOUND)));
    }

    @Test
    void defaultSoundSerializesToABareString() {
        SoundDefinition definition = SoundDefinition.definition()
                .with(SoundDefinition.Sound.sound(id("example", "first"), SoundDefinition.SoundType.SOUND));

        JsonArray sounds = definition.serialize().getAsJsonArray("sounds");
        assertEquals(1, sounds.size());
        assertTrue(sounds.get(0).isJsonPrimitive(),
                "全部取默认值时上游写成裸字符串，不写对象：" + sounds.get(0));
        assertEquals("example:first", sounds.get(0).getAsString());
    }

    @Test
    void minecraftPrefixIsStripped() {
        SoundDefinition definition = SoundDefinition.definition()
                .with(SoundDefinition.Sound.sound(id("minecraft", "block.stone.break"), SoundDefinition.SoundType.SOUND));

        assertEquals("block.stone.break",
                definition.serialize().getAsJsonArray("sounds").get(0).getAsString(),
                "minecraft: 是默认命名空间，上游会把前缀去掉");
    }

    @Test
    void customizedSoundSerializesOnlyTheKeysThatDeviate() {
        SoundDefinition definition = SoundDefinition.definition()
                .replace(true)
                .subtitle("subtitles.example.custom")
                .with(SoundDefinition.Sound.sound(id("example", "second"), SoundDefinition.SoundType.EVENT)
                        .volume(0.5D)
                        .pitch(1.5D)
                        .weight(3)
                        .stream()
                        .preload()
                        .attenuationDistance(8));

        JsonObject serialized = definition.serialize();
        assertTrue(serialized.get("replace").getAsBoolean());
        assertEquals("subtitles.example.custom", serialized.get("subtitle").getAsString());

        JsonObject sound = serialized.getAsJsonArray("sounds").get(0).getAsJsonObject();
        assertEquals("example:second", sound.get("name").getAsString());
        assertEquals("event", sound.get("type").getAsString());
        assertEquals(0.5F, sound.get("volume").getAsFloat());
        assertEquals(1.5F, sound.get("pitch").getAsFloat());
        assertEquals(3, sound.get("weight").getAsInt());
        assertTrue(sound.get("stream").getAsBoolean());
        assertTrue(sound.get("preload").getAsBoolean());
        assertEquals(8, sound.get("attenuation_distance").getAsInt());
    }

    @Test
    void defaultsAreOmittedFromTheObjectForm() {
        SoundDefinition definition = SoundDefinition.definition()
                .with(SoundDefinition.Sound.sound(id("example", "third"), SoundDefinition.SoundType.SOUND).weight(2));

        JsonObject sound = definition.serialize().getAsJsonArray("sounds").get(0).getAsJsonObject();
        assertEquals("example:third", sound.get("name").getAsString());
        assertEquals(2, sound.get("weight").getAsInt());
        assertTrue(!sound.has("volume") && !sound.has("pitch") && !sound.has("stream")
                        && !sound.has("preload") && !sound.has("attenuation_distance") && !sound.has("type"),
                "默认值不许写进 JSON（会把默认钉死），实际写出：" + sound);
    }

    @Test
    void emptyDefinitionIsRejectedAtSerialization() {
        SoundDefinition definition = SoundDefinition.definition();
        IllegalStateException thrown = assertThrows(IllegalStateException.class, definition::serialize);
        // 文案逐字取上游字节码（`SoundDefinition.serialize()` 里的 ldc：`Unable to serialize a sound definition that has no sounds!`）：
        // 这是给模组作者看的 datagen 报错，不是给玩家的界面文案，所以按上游英文原句钉住。
        assertEquals("Unable to serialize a sound definition that has no sounds!", thrown.getMessage());
    }
}
