package net.minecraftforge.common.world;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.Objects;
import net.minecraft.class_1959;

/**
 * 生物群系气候设置的构建器（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.world.ClimateSettingsBuilder}，成员面逐条取自
 * {@code forge-1.20.1-47.4.28-universal.jar} 的 {@code javap -p}）。
 *
 * <p><b>为什么由我们提供</b>：DataGen 与模组改造生物群系时拿它改「有没有降水、温度、温度修正器、湿度」，
 * 而 {@code Biome.ClimateSettings} 是原版类型，Forge 在这个类型上多做了一层可写外壳。上游 Forge 的 jar
 * 不进运行期 classpath（唯一主导原则），所以这份类型由宿主实现，只由宿主加载器 define。
 *
 * <p><b>命名空间</b>：编译期与运行期统一 intermediary，{@code Biome} 写 {@code net.minecraft.class_1959}、
 * {@code Biome.ClimateSettings} 写 {@code net.minecraft.class_1959$class_5482}、
 * {@code Biome.TemperatureModifier} 写 {@code net.minecraft.class_1959$class_5484}。
 * 这些名字来自我们自己的映射表（{@code libs/maps/mojmap-intermediary-*.tiny} 两级反查），不是从上游 javap 抄的。
 *
 * <p><b>{@link #build()} 为什么走反射造对象</b>：原版 {@code Biome$ClimateSettings} 的**类**是包内可见，
 * 我们靠 Forge AT（{@code dev/unimute/host/at/forge-47.4.28.cfg} 里那条 {@code public ... Biome$ClimateSettings}）
 * 把它放宽成 public，所以类型本身能出现在签名里；但那条规则只放宽**类**，没有放宽它的**规范构造器**——
 * 而在 vanilla 字节码里那个构造器是 {@code ACC_PRIVATE}（{@code javap -v}: {@code flags: (0x0002)}）。
 * 上游 Forge 是自己改 {@code Biome.java} 把记录体改成 public 的，我们不 patch 原版，所以只能在这一条上走
 * {@code Constructor#setAccessible(true)}：**造出来的仍是原版那个对象**，不是替身、也不是假值。
 * 每一次 {@code build()} 都带一次反射调用（构建器只在数据生成/装载期用，不在 tick 里），不缓存构造器句柄到
 * 不再校验来源的程度——句柄按类名查一次并缓存，类加载器换了会重新查。
 */
public class ClimateSettingsBuilder {

    /** 原版记录的内部名：反射按它查类，避免在类初始化阶段就强制解析这个包内可见的类型。 */
    private static final String CLIMATE_SETTINGS = "net.minecraft.class_1959$class_5482";

    /** 规范构造器的形参（原版字节码顺序：hasPrecipitation, temperature, temperatureModifier, downfall）。 */
    private static final Class<?>[] CANONICAL = {boolean.class, float.class, class_1959.class_5484.class, float.class};

    private boolean hasPrecipitation;

    private float temperature;

    private class_1959.class_5484 temperatureModifier;

    private float downfall;

    private ClimateSettingsBuilder(boolean hasPrecipitation, float temperature,
            class_1959.class_5484 temperatureModifier, float downfall) {
        this.hasPrecipitation = hasPrecipitation;
        this.temperature = temperature;
        this.temperatureModifier = Objects.requireNonNull(temperatureModifier, "temperatureModifier");
        this.downfall = downfall;
    }

    /**
     * 从一份已有的气候设置复制一个构建器（上游 {@code copyOf}）：四个分量原样搬过来，之后可改。
     *
     * <p>读的是记录访问器（{@code comp_1187} = hasPrecipitation、{@code comp_844} = temperature、
     * {@code comp_845} = temperatureModifier、{@code comp_846} = downfall）——它们在 intermediary 里就是这四个名字。
     */
    public static ClimateSettingsBuilder copyOf(class_1959.class_5482 settings) {
        Objects.requireNonNull(settings, "settings");
        return new ClimateSettingsBuilder(settings.comp_1187(), settings.comp_844(), settings.comp_845(),
                settings.comp_846());
    }

    /** 按四个分量直接造一个构建器（上游 {@code create}）。 */
    public static ClimateSettingsBuilder create(boolean hasPrecipitation, float temperature,
            class_1959.class_5484 temperatureModifier, float downfall) {
        return new ClimateSettingsBuilder(hasPrecipitation, temperature, temperatureModifier, downfall);
    }

    /**
     * 造出原版记录（上游 {@code build}）。
     *
     * <p>抛出口径：原版构造器拒绝的输入（温度修正器为 {@code null}）在我们这里先被 {@code requireNonNull}
     * 拦住并抛 {@link NullPointerException}，与上游同一个异常类型；反射本身失配（映射换了、类不在）抛
     * {@link IllegalStateException} 并点名缺的是哪个类/哪个构造器——那是我们的缺口，不是模组的输入问题。
     */
    public class_1959.class_5482 build() {
        try {
            Constructor<?> canonical = climateSettings().getDeclaredConstructor(CANONICAL);
            canonical.setAccessible(true);
            return (class_1959.class_5482) canonical.newInstance(hasPrecipitation, temperature, temperatureModifier,
                    downfall);
        } catch (NoSuchMethodException absent) {
            throw new IllegalStateException("原版 " + CLIMATE_SETTINGS + " 上找不到四参规范构造器"
                    + "（映射或原版版本不符，属加载器缺口）", absent);
        } catch (InvocationTargetException refused) {
            Throwable cause = Objects.requireNonNullElse(refused.getCause(), refused);
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("原版 " + CLIMATE_SETTINGS + " 的构造器抛出受检异常：" + cause, cause);
        } catch (ReflectiveOperationException denied) {
            throw new IllegalStateException("造不出原版 " + CLIMATE_SETTINGS + "：" + denied, denied);
        }
    }

    /** 原版记录类；每次按名字查（类加载器换了不会拿到别的一份）。 */
    private static Class<?> climateSettings() {
        try {
            return Class.forName(CLIMATE_SETTINGS, false, ClimateSettingsBuilder.class.getClassLoader());
        } catch (ClassNotFoundException absent) {
            throw new IllegalStateException("宿主加载器里没有原版 " + CLIMATE_SETTINGS
                    + "（索引/映射缺口，属加载器缺陷）", absent);
        }
    }

    /** 这个群系有没有降水（上游 {@code hasPrecipitation}）。 */
    public boolean hasPrecipitation() {
        return hasPrecipitation;
    }

    public void setHasPrecipitation(boolean hasPrecipitation) {
        this.hasPrecipitation = hasPrecipitation;
    }

    /** 基础温度（上游 {@code getTemperature}）。 */
    public float getTemperature() {
        return temperature;
    }

    public void setTemperature(float temperature) {
        this.temperature = temperature;
    }

    /** 温度修正器（上游 {@code getTemperatureModifier}）：{@code NONE} 或 {@code FROZEN}。 */
    public class_1959.class_5484 getTemperatureModifier() {
        return temperatureModifier;
    }

    public void setTemperatureModifier(class_1959.class_5484 temperatureModifier) {
        this.temperatureModifier = Objects.requireNonNull(temperatureModifier, "temperatureModifier");
    }

    /** 湿度（上游 {@code getDownfall}）。 */
    public float getDownfall() {
        return downfall;
    }

    public void setDownfall(float downfall) {
        this.downfall = downfall;
    }
}
