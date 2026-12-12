package net.minecraftforge.common.world;

import java.util.Optional;
import java.util.Objects;
import net.minecraft.class_3414;
import net.minecraft.class_4761;
import net.minecraft.class_4763;
import net.minecraft.class_4967;
import net.minecraft.class_4968;
import net.minecraft.class_5195;
import net.minecraft.class_6880;

/**
 * 生物群系视觉效果的构建器（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.world.BiomeSpecialEffectsBuilder}，成员面逐条取自
 * {@code forge-1.20.1-47.4.28-universal.jar} 的 {@code javap -p}）。
 *
 * <p><b>上游形态</b>：它<b>继承</b>原版 {@code BiomeSpecialEffects.Builder}，只加了「按分量读回来」的那一面
 * （{@code getFogColor} 一类）与两个工厂。所以这里也照抄这个继承关系——不自己另存一份四个颜色，
 * 否则 {@code super.build()} 造出来的对象与我们读到的值会分成两份真相。
 *
 * <p><b>受保护字段</b>：原版 {@code BiomeSpecialEffects.Builder} 的十二个字段在 vanilla 里是 {@code private}，
 * Forge 的 AT（{@code dev/unimute/host/at/forge-47.4.28.cfg} 里 {@code #group protected … BiomeSpecialEffects$Builder *}
 * 那一段，逐条 {@code f_48005_}…{@code f_48016_}）把它们放宽成 {@code protected}。本类是它的子类，
 * 因此可以在 {@code this} 上直接读这些字段——不需要反射，也不需要再存一份。
 *
 * <p><b>命名空间</b>：intermediary。{@code BiomeSpecialEffects} = {@code class_4763}、
 * {@code Builder} = {@code class_4763$class_4764}、{@code GrassColorModifier} = {@code class_4763$class_5486}；
 * 字段与方法的中间名逐条来自 {@code libs/maps/mojmap-intermediary-*.tiny} 的两级反查，
 * **不是**从上游 javap 抄的（上游给的是 SRG/官方名，抄过来就是 {@code cannot find symbol}）。
 */
public class BiomeSpecialEffectsBuilder extends class_4763.class_4764 {

    /**
     * 从一份已有的效果复制构建器（上游 {@code copyOf}）：先按四个颜色建，再把其余八个分量逐个带上。
     *
     * <p>上游用的是「{@code Optional#ifPresent} 才写」的口径——原版 Builder 的八个分量默认就是空
     * {@code Optional}，缺席时不写与写空是同一个结果。这里照抄，避免把「没设」变成「设成 null」。
     */
    public static BiomeSpecialEffectsBuilder copyOf(class_4763 effects) {
        Objects.requireNonNull(effects, "effects");
        BiomeSpecialEffectsBuilder builder = create(effects.method_24387(), effects.method_24388(),
                effects.method_24389(), effects.method_30810());
        builder.method_30818(effects.method_30814());
        effects.method_30811().ifPresent(builder::method_30821);
        effects.method_30812().ifPresent(builder::method_30822);
        effects.method_24390().ifPresent(builder::method_24393);
        effects.method_24939().ifPresent(builder::method_24942);
        effects.method_24940().ifPresent(builder::method_24943);
        effects.method_24941().ifPresent(builder::method_24944);
        effects.method_27345().ifPresent(builder::method_27346);
        return builder;
    }

    /**
     * 用四个颜色建一个构建器（上游 {@code create}）。
     *
     * <p>形参顺序按上游构造器的字节码（{@code iload_1 → m_48019_(fogColor)}、{@code iload_2 → m_48034_(waterColor)}、
     * {@code iload_3 → m_48037_(waterFogColor)}、{@code iload 4 → m_48040_(skyColor)}），不是按名字猜的。
     */
    public static BiomeSpecialEffectsBuilder create(int fogColor, int waterColor, int waterFogColor, int skyColor) {
        return new BiomeSpecialEffectsBuilder(fogColor, waterColor, waterFogColor, skyColor);
    }

    /** 上游同款：{@code protected}，四个颜色分别落进父类那四个 {@code OptionalInt}。 */
    protected BiomeSpecialEffectsBuilder(int fogColor, int waterColor, int waterFogColor, int skyColor) {
        super();
        method_24392(fogColor);
        method_24395(waterColor);
        method_24397(waterFogColor);
        method_30820(skyColor);
    }

    /** 雾色（上游 {@code getFogColor}）。没设过时父类存的是空 {@code OptionalInt}，读它抛 {@code NoSuchElementException}——与上游同一个结局。 */
    public int getFogColor() {
        return field_22071.getAsInt();
    }

    /** 水色（上游成员名就是 {@code waterColor}，不是 {@code getWaterColor}）。 */
    public int waterColor() {
        return field_22072.getAsInt();
    }

    /** 水雾色（上游 {@code getWaterFogColor}）。 */
    public int getWaterFogColor() {
        return field_22073.getAsInt();
    }

    /** 天空色（上游 {@code getSkyColor}）。 */
    public int getSkyColor() {
        return field_26422.getAsInt();
    }

    /** 草色修正器（上游 {@code getGrassColorModifier}）。 */
    public class_4763.class_5486 getGrassColorModifier() {
        return field_26425;
    }

    /** 树叶色覆盖（上游 {@code getFoliageColorOverride}）。 */
    public Optional<Integer> getFoliageColorOverride() {
        return field_26423;
    }

    /** 草色覆盖（上游 {@code getGrassColorOverride}）。 */
    public Optional<Integer> getGrassColorOverride() {
        return field_26424;
    }

    /** 环境粒子（上游 {@code getAmbientParticle}）。 */
    public Optional<class_4761> getAmbientParticle() {
        return field_22074;
    }

    /** 环境循环音（上游 {@code getAmbientLoopSound}）。 */
    public Optional<class_6880<class_3414>> getAmbientLoopSound() {
        return field_22494;
    }

    /** 环境氛围音（上游 {@code getAmbientMoodSound}）。 */
    public Optional<class_4968> getAmbientMoodSound() {
        return field_22495;
    }

    /** 环境附加音（上游 {@code getAmbientAdditionsSound}）。 */
    public Optional<class_4967> getAmbientAdditionsSound() {
        return field_22496;
    }

    /** 背景音乐（上游 {@code getBackgroundMusic}）。 */
    public Optional<class_5195> getBackgroundMusic() {
        return field_24114;
    }
}
