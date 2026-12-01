package net.minecraftforge.common.capabilities;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.class_2350;
import net.minecraft.class_2487;
import net.minecraft.class_2520;
import net.minecraft.class_2960;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.event.AttachCapabilitiesEvent;

/**
 * 能力容器：原版类（{@code Entity}/{@code ItemStack}/{@code Level}/{@code BlockEntity}）在
 * Forge 里就是靠它当超类，才「身上带着能力」。
 *
 * <h2>它承载什么，怎么装进来</h2>
 *
 * <p>容器自己不认识任何能力。它做三件事：
 * <ol>
 *   <li>{@link #gatherCapabilities()} 在游戏总线上派发 {@code AttachCapabilitiesEvent}，
 *       把监听者 {@code addCapability(key, provider)} 挂上来的提供者按 key 收进容器；</li>
 *   <li>{@link #getCapability} 逐个问这些提供者，第一个「有」的答案就是结果；</li>
 *   <li>{@code invalidateCaps}/{@code reviveCaps} 成批失效与复活，序列化交给实现了
 *       {@link ICapabilitySerializable} 的那些提供者。</li>
 * </ol>
 *
 * <h2>与上游的三处差异（都写在这里，不靠读者猜）</h2>
 *
 * <ol>
 *   <li><b>没有 {@code CapabilityDispatcher}</b>：上游把「有哪些能力、谁提供、怎么合并」折进那个类，
 *       它属于能力登记与派发那条线。这里直接用「挂上来的提供者列表」当承载结构，语义相同
 *       （按 key 去重、逐个问、成批失效），少一层间接。</li>
 *   <li><b>构造器多一个无参形态</b>：上游要求子类 {@code super(Entity.class)}，而原版类的构造器
 *       调的是 {@code super()}（原本指向 {@code Object}）。我们靠换 {@code super_class} 让原版类继承它，
 *       没有补丁面去改那句 {@code super(...)}，所以必须有无参构造；那时基础类型取运行期类，
 *       {@code getClass()} 在构造期就已经是最终类型，语义等价。</li>
 *   <li><b>序列化的 NBT 布局按挂载 key 分组</b>：上游按能力分组。两者对同一份数据自洽（写和读用同一套键），
 *       但**不能与上游产出的存档互相读**——这一条记在能力缺口里，不许当成「和上游一样」。</li>
 * </ol>
 *
 * <p>没 {@code gather} 过就查能力一律给空（上游在没有 dispatcher 时也这样）：
 * 返回空是「这个对象还没装能力」，不是「加载器坏了」；两者不能混成同一个结果。
 */
public class CapabilityProvider<B extends ICapabilityProviderImpl<B>> implements ICapabilityProviderImpl<B> {

    /** 构造期没给基础类型时用它：运行期类在构造期就已是最终类型。 */
    private final Class<?> baseClass;

    /** 挂载 key → 提供者。{@code null} 表示还没 gather 过（与「gather 了但一个都没有」不是一回事）。 */
    private Map<class_2960, ICapabilityProvider> attached;

    /** 上游语义：失效之后 {@code getCapability} 一律给空，直到复活。 */
    private boolean valid = true;

    /** {@code gatherCapabilities(parent)} 交进来的上一层容器（物品 → 物品栈这种链）。 */
    private ICapabilityProvider parentProvider;

    /** 给「换了超类的原版类」用：原版构造器里的 {@code super()} 只能调无参构造。 */
    protected CapabilityProvider() {
        this.baseClass = null;
    }

    protected CapabilityProvider(Class<?> baseClass) {
        this.baseClass = baseClass;
    }

    /** 在游戏总线上派发 {@code AttachCapabilitiesEvent}，把监听者挂上来的提供者收进容器。 */
    protected final void gatherCapabilities() {
        gatherCapabilities(null);
    }

    /**
     * 带上一层容器的收集：上游语义是「先问自己挂的，再问 parent」。
     *
     * <p>重复 gather 直接抛：第二次会把已经挂上的能力覆盖掉一份（同一个 key 两个提供者），
     * 症状是「能力有时在有时不在」，而栈指向调用方构造函数。
     */
    @SuppressWarnings("unchecked")
    protected final void gatherCapabilities(ICapabilityProvider parent) {
        if (attached != null) {
            throw new IllegalStateException("CAPABILITY_PROVIDER_GATHER_TWICE: " + getClass().getName()
                    + " 已经收集过一次能力；重复收集会让同一份状态有两个副本");
        }
        Object provider = getProvider();
        Class<Object> type = (Class<Object>) (baseClass == null ? provider.getClass() : baseClass);
        AttachCapabilitiesEvent<Object> event = new AttachCapabilitiesEvent<>(type, provider);
        MinecraftForge.EVENT_BUS.post(event);
        Map<class_2960, ICapabilityProvider> collected = new LinkedHashMap<>(event.getCapabilities());
        for (Runnable listener : event.getListeners()) {
            listener.run();
        }
        parentProvider = parent;
        attached = Map.copyOf(collected);
    }

    /** 宿主自己的实例；上游同样是这个 {@code (B) this} 的无检查转换。 */
    @SuppressWarnings("unchecked")
    B getProvider() {
        return (B) this;
    }

    @Override
    public <T> LazyOptional<T> getCapability(Capability<T> cap, class_2350 side) {
        if (cap == null) {
            throw new NullPointerException("getCapability 的能力为 null：上游同样 NPE；"
                    + "这里返回空会让调用方以为「没有这个能力」而不是「你传错了参数」");
        }
        Map<class_2960, ICapabilityProvider> current = attached;
        if (!valid || current == null) {
            return LazyOptional.empty();
        }
        for (ICapabilityProvider candidate : current.values()) {
            LazyOptional<T> found = candidate.getCapability(cap, side);
            if (found.isPresent()) {
                return found;
            }
        }
        return parentProvider == null ? LazyOptional.empty() : parentProvider.getCapability(cap, side);
    }

    @Override
    public void invalidateCaps() {
        valid = false;
        Map<class_2960, ICapabilityProvider> current = attached;
        if (current == null) {
            return;
        }
        for (ICapabilityProvider candidate : current.values()) {
            if (candidate instanceof ICapabilityProviderImpl<?> nested) {
                nested.invalidateCaps();
            }
        }
    }

    @Override
    public void reviveCaps() {
        valid = true;
        Map<class_2960, ICapabilityProvider> current = attached;
        if (current == null) {
            return;
        }
        for (ICapabilityProvider candidate : current.values()) {
            if (candidate instanceof ICapabilityProviderImpl<?> nested) {
                nested.reviveCaps();
            }
        }
    }

    /**
     * 两份容器承载的能力集合能不能互相替代。
     *
     * <p>判据是**挂载 key 集合相等**：上游比较的是能力本身，而「哪个 key 挂上了什么」在两份容器里都看得见，
     * 能力身份又只有一份（{@code Capability} 按 {@code ==} 比），所以 key 集合相等与能力集合相等在本实现里同义。
     * 未收集过的容器按空集合算——这正是 {@code null} dispatcher 在上游的含义。
     */
    @Override
    public boolean areCapsCompatible(CapabilityProvider<B> other) {
        Map<class_2960, ICapabilityProvider> mine = attached == null ? Map.of() : attached;
        Map<class_2960, ICapabilityProvider> theirs = other.attached == null ? Map.of() : other.attached;
        return mine.keySet().equals(theirs.keySet());
    }

    /**
     * 把挂了 {@link ICapabilitySerializable} 的那些提供者写成一份 NBT。
     *
     * @return 没收集过能力时 {@code null}（上游同样返回 {@code null}，调用方据此跳过这个键）
     */
    protected final class_2520 serializeCaps() {
        Map<class_2960, ICapabilityProvider> current = attached;
        if (current == null) {
            return null;
        }
        class_2487 out = new class_2487();
        for (Map.Entry<class_2960, ICapabilityProvider> entry : current.entrySet()) {
            if (entry.getValue() instanceof ICapabilitySerializable<?> serializable) {
                class_2520 data = serializable.serializeNBT();
                if (data != null) {
                    out.method_10566(entry.getKey().toString(), data);
                }
            }
        }
        return out;
    }

    /** 读回 {@link #serializeCaps()} 写出的那份 NBT；键对不上的提供者跳过，不是我们的提供者就不属于我们。 */
    @SuppressWarnings({"unchecked", "rawtypes"})
    protected final void deserializeCaps(class_2520 tag) {
        Map<class_2960, ICapabilityProvider> current = attached;
        if (current == null || !(tag instanceof class_2487 compound)) {
            return;
        }
        for (Map.Entry<class_2960, ICapabilityProvider> entry : current.entrySet()) {
            if (!(entry.getValue() instanceof ICapabilitySerializable serializable)) {
                continue;
            }
            class_2520 data = compound.method_10580(entry.getKey().toString());
            if (data != null) {
                serializable.deserializeNBT(data);
            }
        }
    }

    /** 序列化入口的对外形态（上游由子类转发给 {@code serializeCaps}）；供实现了 NBT 接口的子类复用。 */
    protected final <T extends class_2520> T serializeInto(T target) {
        class_2520 data = serializeCaps();
        if (data instanceof class_2487 compound && target instanceof class_2487 into) {
            for (String key : compound.method_10541()) {
                into.method_10566(key, compound.method_10580(key));
            }
        }
        return target;
    }

    /** 与 {@link #serializeInto} 对称的读入入口：只动本容器挂着的那些 key。 */
    protected final void deserializeFrom(class_2520 tag) {
        deserializeCaps(tag);
    }

    /** 容器此刻的形态，给启动自证与报告用（不进玩家摘要）。 */
    public String describe() {
        Map<class_2960, ICapabilityProvider> current = attached;
        if (current == null) {
            return "capability-provider class=" + getClass().getName() + " state=not-gathered";
        }
        return "capability-provider class=" + getClass().getName() + " attached=" + current.size()
                + " keys=" + current.keySet() + " valid=" + valid;
    }
}
