package net.minecraftforge.fluids;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import net.minecraft.class_1297;
import net.minecraft.class_1792;
import net.minecraft.class_1799;
import net.minecraft.class_1814;
import net.minecraft.class_1920;
import net.minecraft.class_2338;
import net.minecraft.class_2561;
import net.minecraft.class_2960;
import net.minecraft.class_3414;
import net.minecraft.class_3610;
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
 * <p><b>已实现</b>：属性读取族全部（{@code getLightLevel}/{@code getDensity}/{@code getTemperature}/{@code getViscosity}/
 * {@code getRarity}，各自带 {@code FluidStack} 与 {@code (FluidState, BlockAndTintGetter, BlockPos)} 两个上游重载）、
 * {@code getDescription}/{@code getDescriptionId}/{@code getSound} 的 {@code FluidStack} 重载、
 * {@code canConvertToSource(FluidStack)}、{@code canHydrate(FluidStack)}，以及
 * {@code Properties} 上对应的 {@code rarity}/{@code canConvertToSource}/{@code canHydrate} 三个 setter。
 * 每个方法体都照上游 47.4.28 {@code javap -p -c} 的形态（属性族是「直接返回字段」，重载族是「转调无参版」）。
 *
 * <p><b>没实现的一族</b>：{@code motionScale}/{@code canDrownIn}/{@code move}/{@code supportsBoating} 这类
 * 「实体在流体里的物理」回调没声明——它们是值生成器在物理循环里调的，我们既没有那条循环，也没有
 * 实体碰撞的上下文。调用会得到 {@code NoSuchMethodError}（指向我们没做），而不是一个假值。
 *
 * <p><b>另一个没实现的</b>：{@code isVanilla()} 要拿 {@code ForgeMod.WATER_TYPE}/{@code ForgeMod.LAVA_TYPE}
 * 两个 {@code RegistryObject} 做同一性比较，而 Forge 的流体注册项在我们的注册表里没有——判据缺输入，
 * 记缺口不假判（不能写成「永远 false」，那会让真实水/岩浆的流体被当自定义流体走错分支）。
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

    /** 密度（上游直接返回字段，默认 1000）。 */
    public int getDensity() {
        return properties.density;
    }

    /** 温度（默认 300，可用于冻伤/蒸发判定）。 */
    public int getTemperature() {
        return properties.temperature;
    }

    /** 黏度（默认 1000）。 */
    public int getViscosity() {
        return properties.viscosity;
    }

    /** 稀有度（默认 {@code Rarity.COMMON}）。 */
    public class_1814 getRarity() {
        return properties.rarity;
    }

    /**
     * 带 {@link FluidStack} 的重载：上游体只有一句 {@code return getLightLevel();}
     * ——栈参数留给子类覆写时读 NBT，基类不看它。
     */
    public int getLightLevel(FluidStack stack) {
        return getLightLevel();
    }

    /** 上游体：{@code return getDensity();}。 */
    public int getDensity(FluidStack stack) {
        return getDensity();
    }

    /** 上游体：{@code return getTemperature();}。 */
    public int getTemperature(FluidStack stack) {
        return getTemperature();
    }

    /** 上游体：{@code return getViscosity();}。 */
    public int getViscosity(FluidStack stack) {
        return getViscosity();
    }

    /** 上游体：{@code return getRarity();}。 */
    public class_1814 getRarity(FluidStack stack) {
        return getRarity();
    }

    /** 上游体：{@code return getLightLevel();}——区块/位置参数留给子类覆写时读方块状态。 */
    public int getLightLevel(class_3610 state, class_1920 level, class_2338 pos) {
        return getLightLevel();
    }

    /** 上游体：{@code return getDensity();}。 */
    public int getDensity(class_3610 state, class_1920 level, class_2338 pos) {
        return getDensity();
    }

    /** 上游体：{@code return getTemperature();}。 */
    public int getTemperature(class_3610 state, class_1920 level, class_2338 pos) {
        return getTemperature();
    }

    /** 上游体：{@code return getViscosity();}。 */
    public int getViscosity(class_3610 state, class_1920 level, class_2338 pos) {
        return getViscosity();
    }

    /** 上游体：{@code return getDescriptionId();}。 */
    public String getDescriptionId(FluidStack stack) {
        return getDescriptionId();
    }

    /**
     * 上游体：{@code Component.translatable(getDescriptionId(stack))}——按翻译键取译文，
     * 与无参 {@link #getDescription()} 同一形态，所以直接转调它。
     */
    public class_2561 getDescription(FluidStack stack) {
        return getDescription();
    }

    /** 上游体：{@code return getSound(action);}。 */
    public class_3414 getSound(FluidStack stack, SoundAction action) {
        return getSound(action);
    }

    /** 能不能无限取源（上游直接返回属性字段，默认 {@code false}）。 */
    public boolean canConvertToSource(FluidStack stack) {
        return properties.canConvertToSource;
    }

    /** 能不能给海绵/湿海绵那类「含水」行为供水（上游直接返回属性字段，默认 {@code false}）。 */
    public boolean canHydrate(FluidStack stack) {
        return properties.canHydrate;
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

        private class_1814 rarity = class_1814.field_8906;

        private boolean canConvertToSource = false;

        private boolean canHydrate = false;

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
            properties.descriptionId = "fluid." + namespaceOf(stillFluidId) + "." + pathOf(stillFluidId);
            return properties;
        }

        /**
         * 命名空间 / 路径从 {@code toString()} 里拆（不调 {@code getNamespace()}/{@code getPath()} 被映射后的名字：
         * {@code toString()} 不依赖被映射的访问器名，在 official / intermediary / yarn 三种视图下都成立）。
         * {@code toString()} 对 {@code minecraft} 会省略前缀，所以缺省分支要把 {@code minecraft} 补回来
         * ——否则默认命名空间的流体描述键会变成 {@code fluid.stone}。
         */
        private static String namespaceOf(class_2960 location) {
            String text = location.toString();
            int colon = text.indexOf(':');
            return colon < 0 ? "minecraft" : text.substring(0, colon);
        }

        private static String pathOf(class_2960 location) {
            String text = location.toString();
            int colon = text.indexOf(':');
            return colon < 0 ? text : text.substring(colon + 1);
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

        /** 稀有度（默认 {@code Rarity.COMMON}）。 */
        public Properties rarity(class_1814 rarity) {
            this.rarity = Objects.requireNonNull(rarity, "rarity");
            return this;
        }

        /** 能不能无限取源。 */
        public Properties canConvertToSource(boolean value) {
            this.canConvertToSource = value;
            return this;
        }

        /** 能不能供水（海绵那类）。 */
        public Properties canHydrate(boolean value) {
            this.canHydrate = value;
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
