package net.minecraftforge.fluids;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import net.minecraft.class_1297;
import net.minecraft.class_1792;
import net.minecraft.class_1799;
import net.minecraft.class_2561;
import net.minecraft.class_2960;
import net.minecraft.class_3414;
import net.minecraftforge.common.SoundAction;

/**
 * 一种流体的属性面（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.fluids.FluidType}）。
 *
 * <p>上游 javap 原文：构造器只有 {@code FluidType(FluidType.Properties)}；{@code isAir()} 与
 * {@code isLighterThanAir()} 是 {@code final}（模组不许覆写，值来自 {@code Properties}）；
 * {@code getDescription()}/{@code getDescriptionId()}/{@code getLightLevel()}/{@code getSound(SoundAction)}/
 * {@code getBucket(FluidStack)} 可覆写。
 *
 * <p>create/registrate 侧引用 23 次（{@code getLightLevel}6 {@code isLighterThanAir}5 {@code getBucket}4
 * {@code <init>}3 {@code isAir}2 {@code getDescription}/{@code getSound}/{@code getDescriptionId} 各 1），
 * 且都是**模组覆写自己那份子类**——所以这些成员必须是我们这个基类上真实存在、签名可覆写的。
 *
 * <p><b>没实现的一族</b>：{@code motionScale}/{@code canDrownIn}/{@code move}/{@code supportsBoating} 这类
 * 「实体在流体里的物理」回调没声明——它们是值生成器在物理循环里调的，我们既没有那条循环，也没有
 * 实体碰撞的上下文。调用会得到 {@code NoSuchMethodError}（指向我们没做），而不是一个假值。
 */
public class FluidType {

    /** 一桶的体积（上游同名常量，模组拿它换算）。 */
    public static final int BUCKET_VOLUME = 1000;

    protected final Properties properties;

    /** 声音表：动作 → 音效，与上游同一套键（{@link SoundAction} 的值相等语义）。 */
    protected final Map<SoundAction, class_3414> sounds = new LinkedHashMap<>();

    public FluidType(Properties properties) {
        this.properties = Objects.requireNonNull(properties, "properties");
        if (properties.bucketSound != null) {
            this.sounds.put(properties.bucketSound.action(), properties.bucketSound.event());
        }
    }

    /**
     * 显示名：可覆写（上游默认**按翻译键取译文**）。
     *
     * <p>{@code method_43469} = {@code Component.translatable(String, Object...)}、
     * {@code method_43470} = {@code Component.literal(String)}（两个名字取自索引 jar 的 {@code javap} 原文）。
     * 这里必须是 translatable：用 literal 会把翻译键当成正文直接显示，玩家看到 {@code fluid.mymod.chocolate}
     * 这样的原始键——**那不是「少了个功能」，是绕过了整层本地化**，而且看起来像我们没做翻译。
     */
    public class_2561 getDescription() {
        return class_2561.method_43469(properties.descriptionId);
    }

    /** 翻译键。 */
    public String getDescriptionId() {
        return properties.descriptionId;
    }

    /** 光照等级（0–15）。 */
    public int getLightLevel() {
        return properties.lightLevel;
    }

    /** 某种动作对应的音效；没有就回 null（上游语义：没有声音是可接受状态）。 */
    public class_3414 getSound(SoundAction action) {
        return sounds.get(action);
    }

    /** 装这种流体的桶；没配就在 {@code Properties} 里没有桶，返回空栈单例（真值，不是编的）。 */
    public class_1799 getBucket(FluidStack stack) {
        if (properties.bucket == null) {
            return class_1799.field_8037;
        }
        return new class_1799(properties.bucket.get());
    }

    /** 是不是「空气」（上游 final：值来自属性，模组不许改判据）。 */
    public final boolean isAir() {
        return properties.air;
    }

    /** 比空气轻（上游 final，同上）。 */
    /**
     * 实体能不能在这种流体里游泳。
     *
     * <p>上游 47.4.28 字节码只有两条：{@code aload_0; getfield canSwim; ireturn}——返回值来自构造期
     * {@code Properties} 里的开关，**不看实体参数**。默认 {@code false}（上游 `Properties.canSwim` 的初值），
     * 有水性的流体在 {@code Properties} 上自己调 {@code canSwim(true)}。
     */
    public boolean canSwim(class_1297 entity) {
        return properties.canSwim;
    }

    public final boolean isLighterThanAir() {
        return properties.lighterThanAir;
    }

    /** 属性表：模组在构造自己那份 {@code FluidType} 之前逐项设值（上游同名内部类）。 */
    public static class Properties {

        private String descriptionId = "";

        private int lightLevel = 0;

        private int density = 1000;

        private int viscosity = 1000;

        private int temperature = 300;

        private boolean air = false;

        private boolean lighterThanAir = false;

        private boolean canSwim = false;

        private Supplier<class_1792> bucket;

        private BucketSound bucketSound;

        /** 上游的入口（{@code create()} 无参把描述键留空，由调用方再设）。 */
        public static Properties create() {
            return new Properties();
        }

        /** 上游的入口：带上资源位置，用它拼默认的描述键（{@code fluid.<namespace>.<path>}）。 */
        public static Properties create(class_2960 stillFluidId) {
            Properties properties = new Properties();
            properties.descriptionId = "fluid." + stillFluidId.method_12836() + "." + stillFluidId.method_12832();
            return properties;
        }

        public Properties descriptionId(String descriptionId) {
            this.descriptionId = descriptionId;
            return this;
        }

        public Properties lightLevel(int lightLevel) {
            this.lightLevel = lightLevel;
            return this;
        }

        public Properties density(int density) {
            this.density = density;
            return this;
        }

        public Properties viscosity(int viscosity) {
            this.viscosity = viscosity;
            return this;
        }

        public Properties temperature(int temperature) {
            this.temperature = temperature;
            return this;
        }

        /** 标成「空气」（{@code isAir()} 的唯一来源）。 */
        public Properties air() {
            this.air = true;
            return this;
        }

        /** 比空气轻（上浮）。 */
        /** 上游同名开关：这种流体里能不能游泳。 */
        public Properties canSwim(boolean value) {
            this.canSwim = value;
            return this;
        }

        public Properties lighterThanAir() {
            this.lighterThanAir = true;
            return this;
        }

        /** 配一个桶物品。 */
        public Properties bucket(Supplier<class_1792> bucket) {
            this.bucket = Objects.requireNonNull(bucket, "bucket");
            return this;
        }

        /** 配一个桶相关的声音（{@code BUCKET_FILL}/{@code BUCKET_EMPTY}…）。 */
        public Properties sound(SoundAction action, class_3414 event) {
            this.bucketSound = new BucketSound(Objects.requireNonNull(action, "action"),
                    Objects.requireNonNull(event, "event"));
            return this;
        }
    }

    /** 一对「动作 + 音效」：构造时装进 {@link #sounds}，只在这一个地方被读。 */
    private record BucketSound(SoundAction action, class_3414 event) {}
}
