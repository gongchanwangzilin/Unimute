package net.minecraftforge.common.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.class_2960;

/**
 * 声音事件定义（对标 Forge 1.20.1 / 47.4.28 的 {@code net.minecraftforge.common.data.SoundDefinition}）。
 *
 * <p>上游形状（{@code javap -p -s} 原文）：{@code public final class SoundDefinition}，私有构造器，
 * 入口是静态 {@link #definition()}；三个可写字段 {@code sounds}/{@code replace}/{@code subtitle}，
 * 以及两个包内可见方法 {@code soundList()} 与 {@code serialize()}——后者只由 {@code SoundDefinitionsProvider}
 * 写 {@code sounds.json} 时消费，所以不是 public。
 *
 * <p>语义逐条照 47.4.28 {@code javap -p -c}：
 * <ul>
 *   <li>{@code serialize()} 在没有声音时抛 {@code IllegalStateException("Unable to serialize a sound definition that has no sounds!")}
 *       ——上游就是这么拒绝空定义，不写一个空 {@code sounds} 数组去骗数据包加载器；</li>
 *   <li>{@code replace} 只在为 {@code true} 时写进 JSON（缺这个键的原版语义是「合并」）；</li>
 *   <li>{@code subtitle} 只在非 {@code null} 时写；</li>
 *   <li>每个声音元素交给 {@link Sound#serialize()}。</li>
 * </ul>
 *
 * <p><b>谁消费它</b>：模组的 {@code SoundDefinitionsProvider} 子类构造 {@link SoundDefinition} 并交给
 * {@code SoundDefinitionsProvider} 写盘；{@code definition()} 与三个 setter 是模组直接调的公开面，
 * {@code serialize()} 只由本包内的 provider 调。
 */
public final class SoundDefinition {

    private final List<Sound> sounds = new ArrayList<>();

    private boolean replace;

    private String subtitle;

    private SoundDefinition() {
    }

    /** 上游入口：一个新的空定义（必须至少 {@code with} 一个声音才能序列化）。 */
    public static SoundDefinition definition() {
        return new SoundDefinition();
    }

    /** 覆盖同名声音事件（{@code true} 写进 JSON 的 {@code replace} 键）。 */
    public SoundDefinition replace(boolean replace) {
        this.replace = replace;
        return this;
    }

    /** 字幕翻译键。 */
    public SoundDefinition subtitle(String subtitle) {
        this.subtitle = subtitle;
        return this;
    }

    /** 加一个声音条目。 */
    public SoundDefinition with(Sound sound) {
        this.sounds.add(sound);
        return this;
    }

    /** 加多个声音条目（上游就是逐个 {@code add}，顺序即传入顺序）。 */
    public SoundDefinition with(Sound... sounds) {
        this.sounds.addAll(Arrays.asList(sounds));
        return this;
    }

    /** 包内可见：{@code SoundDefinitionsProvider} 读它决定这一条要不要单独成文件。 */
    List<Sound> soundList() {
        return sounds;
    }

    /**
     * 包内可见：折成 {@code sounds.json} 里的一段。空定义直接抛，与上游同一条消息。
     */
    JsonObject serialize() {
        if (sounds.isEmpty()) {
            throw new IllegalStateException("Unable to serialize a sound definition that has no sounds!");
        }
        JsonObject json = new JsonObject();
        if (replace) {
            json.addProperty("replace", true);
        }
        if (subtitle != null) {
            json.addProperty("subtitle", subtitle);
        }
        JsonArray array = new JsonArray();
        for (Sound sound : sounds) {
            array.add(sound.serialize());
        }
        json.add("sounds", array);
        return json;
    }

    /**
     * 一个声音条目（对标上游 {@code SoundDefinition$Sound}）。
     *
     * <p>默认值取自上游构造器字节码：{@code volume=1f}、{@code pitch=1f}、{@code weight=1}、
     * {@code stream=false}、{@code attenuationDistance=16}、{@code preload=false}，类型缺省
     * {@link SoundType#SOUND}。三个 setter 的非法值判定是同一条消息的三个变体（原文见各处 javadoc）。
     */
    public static final class Sound {

        private static final SoundType DEFAULT_TYPE = SoundType.SOUND;

        private static final String MINECRAFT_PREFIX = "minecraft:";

        private static final float DEFAULT_VOLUME = 1.0F;

        private static final float DEFAULT_PITCH = 1.0F;

        private static final int DEFAULT_WEIGHT = 1;

        private static final boolean DEFAULT_STREAM = false;

        private static final int DEFAULT_ATTENUATION_DISTANCE = 16;

        private static final boolean DEFAULT_PRELOAD = false;

        private final class_2960 name;

        private final SoundType type;

        private float volume = DEFAULT_VOLUME;

        private float pitch = DEFAULT_PITCH;

        private int weight = DEFAULT_WEIGHT;

        private boolean stream = DEFAULT_STREAM;

        private int attenuationDistance = DEFAULT_ATTENUATION_DISTANCE;

        private boolean preload = DEFAULT_PRELOAD;

        private Sound(class_2960 name, SoundType type) {
            this.name = name;
            this.type = type;
        }

        /** 入口：声音资源位置 + 事件类型。 */
        public static Sound sound(class_2960 name, SoundType type) {
            return new Sound(name, type);
        }

        /** 音量（{@code double} 形态：上游先窄化成 {@code float} 再走校验）。 */
        public Sound volume(double volume) {
            return volume((float) volume);
        }

        /** 音量；非正数抛 {@code IllegalArgumentException}（上游门上写的是「必须为正」）。 */
        public Sound volume(float volume) {
            if (volume <= 0.0F) {
                throw new IllegalArgumentException(
                        "Volume must be positive for sound " + name + ", but instead got " + volume);
            }
            this.volume = volume;
            return this;
        }

        /** 音高（{@code double} 形态：同上先窄化）。 */
        public Sound pitch(double pitch) {
            return pitch((float) pitch);
        }

        /** 音高；非正数抛（消息与上游一致，只换了参数）。 */
        public Sound pitch(float pitch) {
            if (pitch <= 0.0F) {
                throw new IllegalArgumentException(
                        "Pitch must be positive for sound " + name + ", but instead got " + pitch);
            }
            this.pitch = pitch;
            return this;
        }

        /** 权重；非正数抛（上游原文 {@code Weight has to be a positive number in sound …}）。 */
        public Sound weight(int weight) {
            if (weight <= 0) {
                throw new IllegalArgumentException(
                        "Weight has to be a positive number in sound " + name + ", but instead got " + weight);
            }
            this.weight = weight;
            return this;
        }

        /** 标记为流式播放。 */
        public Sound stream() {
            return stream(true);
        }

        /** 流式播放开关。 */
        public Sound stream(boolean stream) {
            this.stream = stream;
            return this;
        }

        /** 衰减距离（默认 16）。 */
        public Sound attenuationDistance(int attenuationDistance) {
            this.attenuationDistance = attenuationDistance;
            return this;
        }

        /** 标记为预加载。 */
        public Sound preload() {
            return preload(true);
        }

        /** 预加载开关。 */
        public Sound preload(boolean preload) {
            this.preload = preload;
            return this;
        }

        /**
         * 包内可见：能不能写成短形态（一个字符串）。
         *
         * <p>上游判据是「类型是缺省、且六个值全都是缺省值」，任一不同就走对象形态——所以短形态不是
         * 「只写了名字」的简写，而是「什么都没改」的精确等价。
         */
        private boolean canBeInShortForm() {
            return type == DEFAULT_TYPE
                    && volume == DEFAULT_VOLUME
                    && pitch == DEFAULT_PITCH
                    && weight == DEFAULT_WEIGHT
                    && stream == DEFAULT_STREAM
                    && attenuationDistance == DEFAULT_ATTENUATION_DISTANCE
                    && preload == DEFAULT_PRELOAD;
        }

        /**
         * 缺省命名空间（{@code minecraft}）时只写路径，否则写完整 {@code 命名空间:路径}（上游同形）。
         *
         * <p><b>判据为什么写在 {@code toString()} 上</b>：{@code toString()} 不依赖被映射的访问器名，
         * 在 official / intermediary / yarn 三种视图下都成立（语义就是 {@code namespace:path}）；
         * 而 {@code getNamespace()}/{@code getPath()} 是两个要经过映射的名字，写死任何一种名字都会在
         * 换视图时变成 {@code NoSuchMethodError}。不带 {@code :} 的串按上游语义当成缺省命名空间下的路径。
         */
        private String stripMcPrefix(class_2960 location) {
            String text = location.toString();
            if (!text.contains(":")) {
                return text;
            }
            return text.startsWith(MINECRAFT_PREFIX) ? text.substring(MINECRAFT_PREFIX.length()) : text;
        }

        JsonElement serialize() {
            if (canBeInShortForm()) {
                return new JsonPrimitive(stripMcPrefix(name));
            }
            JsonObject json = new JsonObject();
            json.addProperty("name", stripMcPrefix(name));
            if (type != DEFAULT_TYPE) {
                json.addProperty("type", type.jsonString);
            }
            if (volume != DEFAULT_VOLUME) {
                json.addProperty("volume", volume);
            }
            if (pitch != DEFAULT_PITCH) {
                json.addProperty("pitch", pitch);
            }
            if (weight != DEFAULT_WEIGHT) {
                json.addProperty("weight", weight);
            }
            if (stream) {
                json.addProperty("stream", stream);
            }
            if (preload) {
                json.addProperty("preload", preload);
            }
            if (attenuationDistance != DEFAULT_ATTENUATION_DISTANCE) {
                json.addProperty("attenuation_distance", attenuationDistance);
            }
            return json;
        }
    }

    /**
     * 声音条目类型（对标上游 {@code SoundDefinition$SoundType}）。
     *
     * <p>{@code jsonString} 的取值取自上游 {@code <clinit>} 原文：{@code SOUND("sound")}、{@code EVENT("event")}。
     */
    public enum SoundType {

        SOUND("sound"),

        EVENT("event");

        private final String jsonString;

        SoundType(String jsonString) {
            this.jsonString = jsonString;
        }
    }
}
