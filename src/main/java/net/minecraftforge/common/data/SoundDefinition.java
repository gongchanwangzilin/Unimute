package net.minecraftforge.common.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.List;

/**
 * 一个 {@code sounds.json} 条目（对标 Forge 47.4.28 {@code net.minecraftforge.common.data.SoundDefinition}）。
 *
 * <p>upstream: {@code forge-1.20.1-47.4.28-universal.jar} 的
 * {@code javap -p -c net/minecraftforge/common/data/SoundDefinition}、{@code SoundDefinition$Sound}、
 * {@code SoundDefinition$SoundType}——成员面按签名，序列化按字节码里的字段顺序与默认值判定。
 *
 * <p><b>为什么需要它</b>：模组做数据生成时要写 {@code assets/<modid>/sounds.json}。上游给的是一个不可变链式
 * 构造器（{@code definition().subtitle("…").with(sound(...))}），最后由 {@code SoundDefinitionsProvider}
 * 统一 {@code serialize()} 成 JSON。模组在入口点或数据生成阶段就会构造它，缺这个类等于当场
 * {@code NoClassDefFoundError}。
 *
 * <p><b>与上游一致的两处细节</b>（都来自字节码，不是猜的）：
 * <ul>
 *   <li><b>短形式</b>：一个 {@code Sound} 只有在「类型是 {@link SoundType#SOUND}、音量/音高/权重都是 1、
 *       不 stream、不减衰距离（16）、不 preload」时才写成裸字符串；否则写成对象，且只写<b>偏离默认值</b>的键
 *       （{@code type}/{@code volume}/{@code pitch}/{@code weight}/{@code stream}/{@code preload}/
 *       {@code attenuation_distance}）。多写一个等于把默认值钉死，模组以后改默认就改不动了。</li>
 *   <li><b>空定义是错误</b>：没有任何 {@code sound} 的定义在序列化时抛
 *       {@link IllegalStateException}——上游原话 {@code "Unable to serialize a sound definition that has no sounds!"}。
 *       静默产出空数组会让玩家的音效库里多一个「声明了但没声音」的条目。</li>
 * </ul>
 */
public final class SoundDefinition {

    private final List<Sound> sounds = new ArrayList<>();
    private boolean replace;
    private String subtitle;

    private SoundDefinition() {}

    /** 上游入口：一个空定义，随后用 {@link #with(Sound...)} 追加。 */
    public static SoundDefinition definition() {
        return new SoundDefinition();
    }

    /** 是否整表替换原版同名的 {@code sounds.json} 条目（上游直接写成 JSON 的 {@code "replace": true}）。 */
    public SoundDefinition replace(boolean replace) {
        this.replace = replace;
        return this;
    }

    /** 字幕的翻译键。 */
    public SoundDefinition subtitle(String subtitle) {
        this.subtitle = subtitle;
        return this;
    }

    /** 追加一个声音。 */
    public SoundDefinition with(Sound sound) {
        this.sounds.add(sound);
        return this;
    }

    /** 追加多个声音。 */
    public SoundDefinition with(Sound... sounds) {
        for (Sound sound : sounds) {
            with(sound);
        }
        return this;
    }

    /** 本定义里的声音（{@code SoundDefinitionsProvider} 读它）。 */
    List<Sound> soundList() {
        return sounds;
    }

    /**
     * 序列化成 {@code sounds.json} 里的一个条目。
     *
     * @throws IllegalStateException 定义里一个声音都没有（上游同此，见类注释）
     */
    JsonObject serialize() {
        if (sounds.isEmpty()) {
            throw new IllegalStateException("无法序列化没有任何声音的 SoundDefinition（上游同此）");
        }
        JsonObject object = new JsonObject();
        if (replace) {
            object.addProperty("replace", Boolean.TRUE);
        }
        if (subtitle != null) {
            object.addProperty("subtitle", subtitle);
        }
        JsonArray array = new JsonArray();
        for (Sound sound : sounds) {
            array.add(sound.serialize());
        }
        object.add("sounds", array);
        return object;
    }

    /** 一个声音条目（上游 {@code SoundDefinition$Sound}）。 */
    public static final class Sound {

        /** {@code sounds.json} 里的默认命名空间前缀。 */
        private static final String MINECRAFT_PREFIX = "minecraft:";

        private static final SoundType DEFAULT_TYPE = SoundType.SOUND;
        private static final float DEFAULT_VOLUME = 1.0F;
        private static final float DEFAULT_PITCH = 1.0F;
        private static final int DEFAULT_WEIGHT = 1;
        private static final boolean DEFAULT_STREAM = false;
        private static final int DEFAULT_ATTENUATION_DISTANCE = 16;
        private static final boolean DEFAULT_PRELOAD = false;

        private final net.minecraft.class_2960 name;
        private final SoundType type;
        private float volume = DEFAULT_VOLUME;
        private float pitch = DEFAULT_PITCH;
        private int weight = DEFAULT_WEIGHT;
        private boolean stream = DEFAULT_STREAM;
        private int attenuationDistance = DEFAULT_ATTENUATION_DISTANCE;
        private boolean preload = DEFAULT_PRELOAD;

        private Sound(net.minecraft.class_2960 name, SoundType type) {
            this.name = name;
            this.type = type;
        }

        /** 一个声音：名字（资源位置）与类型。 */
        public static Sound sound(net.minecraft.class_2960 name, SoundType type) {
            return new Sound(name, type);
        }

        public Sound volume(double volume) {
            this.volume = (float) volume;
            return this;
        }

        public Sound volume(float volume) {
            this.volume = volume;
            return this;
        }

        public Sound pitch(double pitch) {
            this.pitch = (float) pitch;
            return this;
        }

        public Sound pitch(float pitch) {
            this.pitch = pitch;
            return this;
        }

        public Sound weight(int weight) {
            this.weight = weight;
            return this;
        }

        public Sound stream() {
            return stream(true);
        }

        public Sound stream(boolean stream) {
            this.stream = stream;
            return this;
        }

        public Sound attenuationDistance(int attenuationDistance) {
            this.attenuationDistance = attenuationDistance;
            return this;
        }

        public Sound preload() {
            return preload(true);
        }

        public Sound preload(boolean preload) {
            this.preload = preload;
            return this;
        }

        net.minecraft.class_2960 name() {
            return name;
        }

        SoundType type() {
            return type;
        }

        /** 写成一个条目：能写短形式就写裸字符串，否则只写偏离默认值的键（见类注释）。 */
        JsonElement serialize() {
            if (canBeInShortForm()) {
                return new JsonPrimitive(stripMcPrefix(name));
            }
            JsonObject object = new JsonObject();
            object.addProperty("name", stripMcPrefix(name));
            if (type != DEFAULT_TYPE) {
                object.addProperty("type", type.jsonString);
            }
            if (volume != DEFAULT_VOLUME) {
                object.addProperty("volume", Float.valueOf(volume));
            }
            if (pitch != DEFAULT_PITCH) {
                object.addProperty("pitch", Float.valueOf(pitch));
            }
            if (weight != DEFAULT_WEIGHT) {
                object.addProperty("weight", Integer.valueOf(weight));
            }
            if (stream) {
                object.addProperty("stream", Boolean.valueOf(stream));
            }
            if (preload) {
                object.addProperty("preload", Boolean.valueOf(preload));
            }
            if (attenuationDistance != DEFAULT_ATTENUATION_DISTANCE) {
                object.addProperty("attenuation_distance", Integer.valueOf(attenuationDistance));
            }
            return object;
        }

        private boolean canBeInShortForm() {
            return type == DEFAULT_TYPE
                    && volume == DEFAULT_VOLUME
                    && pitch == DEFAULT_PITCH
                    && weight == DEFAULT_WEIGHT
                    && !stream
                    && attenuationDistance == DEFAULT_ATTENUATION_DISTANCE
                    && !preload;
        }

        /**
         * {@code minecraft:} 前缀在 {@code sounds.json} 里是默认命名空间，上游会去掉它。
         *
         * <p>判据写在 {@code toString()} 上而不是 {@code getNamespace()}/{@code getPath()}：这两个访问器在
         * 我们运行期的 {@code class_2960} 上叫的是 mojmap 名（{@code m_135827_}/{@code m_135815_}），
         * 直接写 intermediary 名会在运行期 {@code NoSuchMethodError}；{@code toString()} 是三种命名空间里都存在的唯一共同面。
         */
        private static String stripMcPrefix(net.minecraft.class_2960 name) {
            String text = name.toString();
            return text.startsWith(MINECRAFT_PREFIX) ? text.substring(MINECRAFT_PREFIX.length()) : text;
        }
    }

    /** 声音条目的类型：普通音效还是事件引用（上游 {@code "sound"} / {@code "event"}）。 */
    public enum SoundType {

        SOUND("sound"),

        EVENT("event");

        private final String jsonString;

        SoundType(String jsonString) {
            this.jsonString = jsonString;
        }
    }
}
