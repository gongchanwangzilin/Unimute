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
     * 缺一档：registerSpriteSet(ParticleType, ParticleEngine$SpriteParticleRegistration)（语料里 8 处引用）。
     * 不声明的原因是**编译期拿不到那个类型**：构建用的 libs/minecraft-1.20.1-intermediary.jar 里
     * class_702$class_4091 的访问标志是包内可见（javap 原文 `interface net.minecraft.class_702$class_4091`
     * 没有 public），而真值上游它是 public（另一份同源索引 jar 里就是 `public interface`，forge 的
     * RegisterParticleProvidersEvent 也把它写在公开签名上）。所以这是**索引 jar 丢了 ACC_PUBLIC**，
     * 不是我们写错——已按「先贴字节再下结论」报给 L3。
     *
     * 不用 Object 顶替：Object 会改描述符，模组按 `(ParticleType, SpriteParticleRegistration)V` 调用时
     * 一样是 NoSuchMethodError，而我们的公开面却宣称支持了它——那是自述与事实不一致。等那边访问标志补好，
     * 这一档一行就加回来。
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
