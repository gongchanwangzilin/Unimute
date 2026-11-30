package dev.unimute.convert;

import dev.unimute.preflight.host.HostMemberProjection;
import dev.unimute.preflight.host.HostNameMappings;
import dev.unimute.preflight.host.MappingProfile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * 把「模组字节码里写的目标类名」投影到运行期命名空间（1.20.1 上是 intermediary）。
 *
 * <h2>为什么需要它</h2>
 *
 * <p>{@code @Mixin(targets = "net.minecraft.world.entity.projectile.AbstractArrow")}、方法注解的 {@code target}、
 * 以及 mixin 配置里的 {@code targets}，写的常常是 <b>mojmap</b> 名（Forge 制品没有 refmap 可贴），
 * 而宿主索引只有 intermediary 名。这个名字原样进 IR，下游只会得出「宿主里没有这个类」——
 * 一件正常的 Forge 模组因此被判死，而真相是我们少了一步投影。静默留着原名等于把我们的债记到模组头上。
 *
 * <h2>为什么只有一个实现，两个来源</h2>
 *
 * <p>表可以从两个地方来：{@code -Dunimute.mojmapMappings} / {@code -Dunimute.intermediaryMappings} 两个属性，
 * 或者装配层（{@code NestedModules.collect}）传进来的 {@link HostMemberProjection}。<b>两种来源只决定「表从哪来」，
 * 不决定「怎么判」</b>：判据、解析顺序、换不出来时的结局都只在本类里写一次。
 * 长出第二份判断的后果是「测试走的路不是产品走的路」，那种绿是最贵的一种。
 *
 * <h2>换不出来时怎么办</h2>
 *
 * <p>这里<b>不</b>自造声明名：未登记的声明名会被 {@code GapLedger} 判成 blocked、由 CLS-006 硬拒整件制品
 * （实测过：45 件里 40 件当场被拒）。所以换不出来就返回空，由调用方保持今天的形态；
 * 「记一条债」那一步要等缺口码登记到才能接上。
 */
public final class TargetProjection {

    /** 属性名：mojmap（proguard）侧映射表路径。 */
    public static final String MOJMAP_PROPERTY = "unimute.mojmapMappings";

    /** 属性名：intermediary（tiny v2）侧映射表路径。 */
    public static final String INTERMEDIARY_PROPERTY = "unimute.intermediaryMappings";

    private final HostMemberProjection projection;
    private final String runtimeNamespace;

    private TargetProjection(HostMemberProjection projection, String runtimeNamespace) {
        this.projection = projection;
        this.runtimeNamespace = runtimeNamespace;
    }

    /**
     * 没有表时：什么都不投影，也不猜。
     *
     * <p>运行期命名空间必须由调用方按**制品的版本声明**给（{@link MappingProfile}），不在这里取默认版本——
     * 取默认会让「这个制品按哪个版本写的」在缺席时被悄悄替换成我们的目标版本。
     */
    public static TargetProjection absent(MappingProfile profile) {
        return new TargetProjection(null, profile.runtimeNamespace());
    }

    /** 装配层传进来的表（产品路径应当走这个）。 */
    public static TargetProjection of(HostMemberProjection projection, MappingProfile profile) {
        if (projection == null) {
            return absent(profile);
        }
        return new TargetProjection(projection, profile.runtimeNamespace());
    }

    /**
     * 属性来源：两个属性都给齐才建；缺一个就当没有表（<b>不猜</b>，也不退回单表）。
     *
     * <p>为什么必须两张：mojmap→intermediary 是两个命名空间之间的投影，只有一张表时不知道另一侧叫什么。
     * 返回空让调用方保持今天的形态，而不是拿 mojmap 名当运行期名用。
     */
    public static TargetProjection shared(MappingProfile profile) {
        String mojmap = System.getProperty(MOJMAP_PROPERTY, "").trim();
        String intermediary = System.getProperty(INTERMEDIARY_PROPERTY, "").trim();
        if (mojmap.isEmpty() || intermediary.isEmpty()) {
            return absent(profile);
        }
        Path mojmapPath = Path.of(mojmap);
        Path intermediaryPath = Path.of(intermediary);
        if (!Files.isRegularFile(mojmapPath) || !Files.isRegularFile(intermediaryPath)) {
            return absent(profile);
        }
        try {
            return of(
                    HostMemberProjection.join(
                            HostNameMappings.fromProguardText(
                                    HostMemberProjection.MOJMAP, mojmapPath),
                            HostNameMappings.fromTinyV2(
                                    HostMemberProjection.INTERMEDIARY, intermediaryPath)),
                    profile);
        } catch (IOException unreadable) {
            // 属性给了路径说明有人明确要求投影；表读不出来是**运算符侧的配置错误**，
            // 静默退回「不投影」会让整批目标名重新落回「宿主里没有这个类」——那是今天最贵的一种错。
            throw new IllegalStateException(
                    "映射表属性给了路径却读不出来：" + MOJMAP_PROPERTY + "=" + mojmap
                            + "、" + INTERMEDIARY_PROPERTY + "=" + intermediary
                            + "（" + unreadable.getClass().getSimpleName() + ": " + unreadable.getMessage() + "）",
                    unreadable);
        }
    }

    /** 有没有可用的表；没有时 {@link #toRuntime} 恒为空。 */
    public boolean present() {
        return projection != null;
    }

    /**
     * 一个目标类名投影到运行期内部名。
     *
     * <p>已经是运行期形态（{@code class_}）的直接原样返回——投影不该把运行期名再转一遍，
     * 那会让本来正确的制品被改动。
     *
     * @param name 点分名或内部名（两种写法真实制品里都有）
     * @return 运行期内部名（{@code net/minecraft/class_…}）；表里没有就是空
     */
    public Optional<String> toRuntime(String name) {
        return Optional.ofNullable(name)
                .map(raw -> raw.replace('.', '/'))
                .filter(raw -> !raw.isBlank())
                .flatMap(this::project);
    }

    /** 投影本体：已经是运行期名就原样给回，否则查表；表里没有就是空（不猜）。 */
    private Optional<String> project(String internal) {
        if (MemberNamespace.classify(internal, java.util.List.of()) == MemberNamespace.INTERMEDIARY) {
            return Optional.of(internal);
        }
        return Optional.ofNullable(projection)
                .map(p -> p.projectClassTo(runtimeNamespace, internal))
                .filter(projected -> !projected.isBlank())
                .filter(projected -> !projected.equals(internal));
    }
}
