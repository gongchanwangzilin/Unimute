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
 * <p>三档全部实现：{@code registerSpriteSet}（贴图集，语料引用 8 次）、{@code registerSpecial}、
 * {@code registerSprite}——它们是同一个问题的三种形态，只做一档会让用另一档的模组静默没有粒子。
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

    /**
     * 用「贴图集」工厂（一张 atlas 上切多个 sprite，语料里引用最多的一档）。
     *
     * <p><b>这一档先前缺着，真因是编译视图没加宽</b>：{@code class_702$class_4091}
     * （上游 {@code ParticleEngine.SpriteParticleRegistration}）在未加宽的原版字节里是
     * package-private（{@code javap} 原文 {@code interface ...} 无 {@code public}），
     * 上游靠 AT 第 98 行 {@code public net.minecraft.client.particle.ParticleEngine$SpriteParticleRegistration}
     * 把它变成公开；我们的加宽视图（{@code widenCompileView} 的产物）已排在 compileOnly 的第一位，
     * 所以现在可以照抄描述符。
     *
     * <p><b>语义与上游的差别写在这里</b>：上游这个方法把登记**直接转给**
     * {@code ParticleEngine.m_107378_(type, registration)}（字节码 {@code invokevirtual}）；
     * 我们在事件构造时手上没有 {@code ParticleEngine} 实例（我们的构造器是无参的），
     * 所以和本类另外两档一样先收进 {@link #particleProviders()} 那张表，由客户端装配点交给引擎。
     * 表项重复按冲突显式拒绝——这条是我们自己的口径，上游是后到覆盖。
     */
    public <T extends net.minecraft.class_2394> void registerSpriteSet(class_2396 type,
            net.minecraft.class_702.class_4091 provider) {
        registerProvider(type, provider, "registerSpriteSet");
    }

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
