package net.minecraftforge.registries;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.class_2960;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;

/**
 * 「我要建一张自己的注册表」事件（对标 Forge 1.20.1-47.4.28 的
 * {@code net.minecraftforge.registries.NewRegistryEvent}）。
 *
 * <p>模组的固定写法是在 mod 总线上订阅它：
 * {@code event.create(new RegistryBuilder<X>().setName(id), reg -> ...)}，拿回的 {@code Supplier} 再交给
 * {@code DeferredRegister.create(...)}。所以这里的 {@code create} 必须真的造出一张<b>同一实例</b>的表——
 * 每次 {@code get()} 都 new 一个的话，模组拿它做身份比较就静默为假。
 *
 * <p><b>我们造的是什么表</b>：{@link StandaloneForgeRegistry}（按表名持有、同名同实例）。
 * 上游这里造的是 {@code ForgeRegistry}（带装填期、快照、id 映射），我们没有那一套；本事件造出来的表
 * 只回答登记与查询，不参与落盘/同步——{@link RegistryBuilder#getSaveToDisc()} 之类的设置被记住但不生效。
 *
 * <p><b>没有做的事（写在明面上）</b>：
 * <ol>
 *   <li>造出来的表<b>不进</b> {@link RegistryManager}：那个管理器的 getter 返回类型是上游的具体类
 *       {@code ForgeRegistry}，装不下这张独立表。所以模组事后用
 *       {@code RegistryManager.ACTIVE.getRegistry(键)} 去回查会拿到 {@code null}——那是我们还没接上的一段，
 *       不是模组写错了。</li>
 *   <li>本事件我们<b>从不派发</b>（装载期没有「建表阶段」）。模组的订阅会被记下，但不会被执行；
 *       等启动链接上 mod 总线那一刻，这里就是入口。</li>
 *   <li>回调在 {@code create} 调用处<b>立即</b>执行（上游在 {@code fill()} 阶段统一执行）。差异只在于时机：
 *       两种形态下表都已经建好了，回调拿到的都是最终实例。</li>
 * </ol>
 */
public class NewRegistryEvent extends Event implements IModBusEvent {

    public NewRegistryEvent() {}

    /** 建一张表、不回调（上游省略版）。 */
    public <V> Supplier<IForgeRegistry<V>> create(RegistryBuilder<V> builder) {
        return create(builder, null);
    }

    /**
     * 建一张表并对它执行一次 {@code callback}（可为 {@code null}）。
     *
     * @throws IllegalStateException builder 没设名字——上游此时在建表阶段才炸，我们在调用处就给出来，
     *                               因为「一张没有名字的表」在这之后无处可查
     */
    @SuppressWarnings("unchecked")
    public <V> Supplier<IForgeRegistry<V>> create(RegistryBuilder<V> builder,
            Consumer<IForgeRegistry<V>> callback) {
        Objects.requireNonNull(builder, "builder");
        class_2960 name = builder.name();
        if (name == null) {
            throw new IllegalStateException("RegistryBuilder 没有 setName：上游在建表时同样无法给这张表一个身份；"
                    + "本加载器在 create 这一行就报，因为之后没有任何地方能再确认它是哪张表");
        }
        IForgeRegistry<V> registry = (IForgeRegistry<V>) (IForgeRegistry<?>)
                StandaloneForgeRegistry.of(name.toString());
        if (callback != null) {
            callback.accept(registry);
        }
        return () -> registry;
    }

    @Override
    public String toString() {
        return "NewRegistryEvent";
    }
}
