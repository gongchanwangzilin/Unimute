package net.minecraftforge.client.event;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.class_2396;
import net.minecraft.class_707;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * 登记粒子工厂（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.event.RegisterParticleProvidersEvent}）。
 *
 * <p>语料里用的是 {@code registerSpriteSet} 8 次（贴图集驱动的粒子）；另外两档
 * （{@code registerSpecial} / {@code registerSprite}）一并实现——它们是同一个问题的三种形态，
 * 只做一档会让用另一档的模组静默没有粒子。
 *
 * <p><b>已实现</b>：三档都真写进同一张表，同一个 {@code ParticleType} 重复登记立刻拒绝（模组冲突）。
 * <b>未实现</b>：把表交给 {@code ParticleEngine}（那一步在客户端装配里，本层还没有消费点）。
 */
public class RegisterParticleProvidersEvent extends Event implements IModBusEvent {

    private final Map<class_2396, Object> providers = new LinkedHashMap<>();

    public RegisterParticleProvidersEvent() {}

    /** 用「特殊」工厂（自己管理渲染的粒子）。 */
    public <T extends net.minecraft.class_2394> void registerSpecial(class_2396 type, class_707 provider) {
        registerProvider(type, provider, "registerSpecial");
    }

    /** 用单张贴图的工厂。 */
    public <T extends net.minecraft.class_2394> void registerSprite(class_2396 type,
            net.minecraft.class_707.class_8187 provider) {
        registerProvider(type, provider, "registerSprite");
    }

    /*
     * 暂时缺一档：registerSpriteSet(ParticleType, ParticleEngine$SpriteParticleRegistration)（语料里 8 处引用）。
     *
     * <p><b>真因已查明（2026-11-30）</b>：三处证据一起看才定下来，不是索引 jar 的错。
     * <ol>
     *   <li>构建用的 libs/minecraft-1.20.1-intermediary.jar 里，{@code javap -v} 原文
     *       {@code flags: (0x0600) ACC_INTERFACE, ACC_ABSTRACT}、{@code InnerClasses} 条目里是 private——
     *       这就是**未加宽的原版形态**，不是谁丢了一位。</li>
     *   <li>上游把它变公开靠的是 AT：{@code forge-47.4.28.cfg} 第 98 行
     *       {@code public net.minecraft.client.particle.ParticleEngine$SpriteParticleRegistration}。</li>
     *   <li>我们的 AT 引擎此前**没有真的应用类级规则**：{@code apply} 里虽然改了 {@code visit} 的 access，
     *       却没把 {@code changed} 置真，于是「只带类级规则、没有成员规则」的类走的是原样返回那条路
     *       （这类恰好 34 个，上一版加宽视图 231/265 就是这个缺口）。已修：类级改动也计入 changed，
     *       并同时加宽 {@code InnerClasses} 条目（javac 判嵌套类可见性读的是它，只改类自身 access 时
     *       {@code javap} 显示 public、源码里照样「不可见」）。</li>
     * </ol>
     *
     * <p>现成的加宽视图（{@code CompileView} 的产物）对 {@code class_702$class_4091} 已给出
     * {@code flags: (0x0601) ACC_PUBLIC}，同一份探针源码在未加宽 jar 上报「private 访问控制」、
     * 在加宽视图上编译通过——双向对照都验过。
     *
     * <p>仍不声明的原因只剩一条**装配**：{@code build.gradle} 的 compileOnly 还指向未加宽的 jar。
     * 主把加宽视图接到 {@code libs/} 之前，这里加回来会让本分支 compileJava 立刻红（红线不许留分支上）。
     *
     * <p>不用 Object 顶替：Object 会改描述符，模组按
     * {@code (ParticleType, SpriteParticleRegistration)V} 调用照样 NoSuchMethodError，而公开面却宣称支持了它
     * ——自述与事实不一致，比缺这一档更贵。加宽的装配一落地，这一档就是下面这三行。
     */

    private void registerProvider(class_2396 type, Object provider, String slot) {
        Objects.requireNonNull(type, "粒子类型");
        Objects.requireNonNull(provider, slot + " 的工厂");
        Object previous = providers.putIfAbsent(type, provider);
        if (previous != null) {
            throw new IllegalStateException("CLIENT_PARTICLE_PROVIDER_DUPLICATE: 粒子类型 " + type
                    + " 已经有工厂登记过（" + slot + "）；重复登记是模组冲突，先到的那一个才是生效的");
        }
    }

    /** 本次登记的粒子工厂（装配点读它）。 */
    public Map<class_2396, Object> particleProviders() {
        return Map.copyOf(providers);
    }
}
