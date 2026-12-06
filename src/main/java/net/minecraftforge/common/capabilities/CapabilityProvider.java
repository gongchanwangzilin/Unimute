package net.minecraftforge.common.capabilities;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.class_2350;
import net.minecraft.class_2487;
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
 *   <li>{@code invalidateCaps}/{@code reviveCaps} 成批失效与复活。</li>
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
 *   <li><b>能力数据完全不落盘</b>：上游的 {@code serializeCaps}/{@code deserializeCaps} 由补丁后的原版类
 *       （{@code ItemStack}、{@code Entity}）在存档写出/读入时调用；我们不拥有那条补丁面，所以这四个成员
 *       （{@code serializeCaps}/{@code serializeInto}/{@code deserializeCaps}/{@code deserializeFrom}）
 *       **留在公开面上、实现体抛 {@code UnsupportedOperationException} 并带
 *       {@code CAPABILITY_DATA_NOT_PERSISTED}**：删掉成员会让模组在保存路径上撞 {@code NoSuchMethodError}——
 *       一个不受我们失败记录机制管的 {@code Error}，绕过所有码与归因；成员在、实现体抛，这一次失败就是我们
 *       写的，会带码出现在摘要里。**不许返回假值、不许返回 null、不许静默吞掉。** 三个条件写死在这里：
 *       <br>① 这是**已知边界**，进启动摘要与交付报告，不只写在本 javadoc 里（玩家会遇到它，改代码的人才会看注释）；
 *       <br>② 后果是**读不出任何能力数据**（物品/实体的附着数据在存档里根本不存在），
 *       表现为**静默少功能而不是崩溃**；写和读各一半都没有，不存在「与上游格式不同」这种程度的问题；
 *       <br>③ 触发点不是「以后要兼容上游存档」，是**任何一次存档重载**：在我们自己的新世界里，世界保存再载入之后
 *       挂在物品/方块实体上的能力就全没了。这不是格式与上游不同，是我们没有写出点——修法只能是在补丁面接上
 *       写出/读入的调用点，不是把方法加回来当摆设。载入已有的 Forge 存档读不回，是同一件事的附带后果。
 *       这条在启动摘要里有一行（{@code capability-storage}），同时进缺口台账
 *       （{@code CAPABILITY_DATA_NOT_PERSISTED}，归 {@code mod=host}，逐件归属要等监听者→模组归属落地）。</li>
 * </ol>
 *
 * <h2>为什么是「首次使用时收集」，不是「构造器里收集」——后来者不要照搬上游</h2>
 *
 * <p>上游把 {@code gatherCapabilities()} 写在补丁后的构造器里，那是**补丁环境**下成立的写法。
 * 我们换的是超类，一样的写法会把**每一次 {@code new ItemStack}** 变成一次
 * {@code AttachCapabilitiesEvent} 的总线派发——世界加载期每秒上万次，而且挂载监听者里再 new 一个
 * 就是无限递归。所以这一版是：{@link #getCapability} / 失效这些入口先走
 * {@code attached()}，**第一次用到时才收集**，并带一个递归闸（收集进行中再进来返回空）。
 * 上游对 {@code ItemStack} 用的也是延迟形态，这里把这个延迟用在四个换过超类的原版类上。
 *
 * <p>没收集过就查能力一律给空（上游在没有 dispatcher 时也这样）：
 * 返回空是「这个对象还没装能力」，不是「加载器坏了」；两者不能混成同一个结果。
 * 代价写清：构造完立刻 {@code invalidateCaps()} 的对象会先触发一次收集，语义不变。
 */
public class CapabilityProvider<B extends ICapabilityProviderImpl<B>> implements ICapabilityProviderImpl<B> {

    /** 构造期没给基础类型时用它：运行期类在构造期就已是最终类型。 */
    private final Class<?> baseClass;

    /** 挂载 key → 提供者。{@code null} 表示还没 gather 过（与「gather 了但一个都没有」不是一回事）。 */
    private Map<class_2960, ICapabilityProvider> attached;

    /** 上游语义：失效之后 {@code getCapability} 一律给空，直到复活。 */
    private boolean valid = true;

    /** 收集进行中：监听者在挂载期回头查同一个对象时不能再进去一次（会无限递归）。 */
    private boolean gathering;

    /** {@code gatherCapabilities(parent)} 交进来的上一层容器（物品 → 物品栈这种链）。 */
    private ICapabilityProvider parentProvider;

    /** 给「换了超类的原版类」用：原版构造器里的 {@code super()} 只能调无参构造。 */
    protected CapabilityProvider() {
        this.baseClass = null;
    }

    protected CapabilityProvider(Class<?> baseClass) {
        this.baseClass = baseClass;
    }

    /** 存档写出/读入未实现的那一族使用的码（缺口表里登记的就是它）。 */
    private static final String CAPABILITY_STORAGE_UNIMPLEMENTED =
            dev.unimute.failure.CapabilityGapCodes.Code.CAPABILITY_DATA_NOT_PERSISTED.code();

    /**
     * 上游 {@code CapabilityProvider#serializeCaps()}（{@code forge-1.20.1-47.4.28}）：把本容器挂着的全部能力写进存档。
     *
     * <p><b>我们没实现它</b>：写出点的调用方是补丁后的原版类（{@code ItemStack}、{@code Entity}），我们不拥有
     * 那条补丁面，所以能力数据完全不落盘（缺口 {@code CAPABILITY_DATA_NOT_PERSISTED}，启动摘要有一行
     * {@code capability-storage}）。<b>触发点是任意一次存档重载</b>：世界保存再载入之后，挂在物品/方块实体上的
     * 能力就全没了——那是静默少功能，不是崩溃。
     *
     * <p><b>为什么不把成员删掉。</b>模组在保存路径上调用它时，删掉得到的是 {@code NoSuchMethodError}——一个不受
     * 我们失败记录机制管的 {@code Error}，绕过所有码与归因，玩家只看到「保存时崩了」。成员在、实现体抛，
     * 这一次失败就是我们写的：带码、进摘要、可归因。
     */
    public class_2487 serializeCaps() {
        throw new UnsupportedOperationException(CAPABILITY_STORAGE_UNIMPLEMENTED
                + "：上游语义是把本容器的能力写进存档，我们不拥有补丁面的写出点（触发点：任意一次存档重载）");
    }

    /**
     * 上游 {@code CapabilityProvider#serializeCaps(CompoundTag)} 的分拆形态：把能力受托写进调用方给的容器。
     *
     * <p>没实现的理由与触发点同 {@link #serializeCaps()}：单件写出去仍然依赖补丁面的调用点。
     */
    public class_2487 serializeInto(class_2487 target) {
        throw new UnsupportedOperationException(CAPABILITY_STORAGE_UNIMPLEMENTED
                + "：上游语义是把本容器的能力受托写进给定容器，我们不拥有补丁面的写出点（触发点：任意一次存档重载）");
    }

    /**
     * 上游 {@code CapabilityProvider#deserializeCaps(CompoundTag)}：从存档把能力读回容器。
     *
     * <p>没实现的理由与触发点同 {@link #serializeCaps()}：读入点的调用方同样是补丁后的原版类。
     */
    public void deserializeCaps(class_2487 tag) {
        throw new UnsupportedOperationException(CAPABILITY_STORAGE_UNIMPLEMENTED
                + "：上游语义是从存档把能力读回容器，我们不拥有补丁面的读入点（触发点：任意一次存档重载）");
    }

    /**
     * 上游 {@code CapabilityProvider#deserializeCaps(CompoundTag)} 的分拆形态：从调用方给的容器读回。
     *
     * <p>没实现的理由与触发点同 {@link #serializeCaps()}。
     */
    public void deserializeFrom(class_2487 source) {
        throw new UnsupportedOperationException(CAPABILITY_STORAGE_UNIMPLEMENTED
                + "：上游语义是从给定容器读回能力，我们不拥有补丁面的读入点（触发点：任意一次存档重载）");
    }

    /** 在游戏总线上派发 {@code AttachCapabilitiesEvent}，把监听者挂上来的提供者收进容器。 */
    protected final void gatherCapabilities() {
        gatherCapabilities((ICapabilityProvider) null);
    }

    /**
     * 带上一层容器的收集：上游语义是「先问自己挂的，再问 parent」。
     *
     * <p>重复调用是**重新收集**而不是错误：上游 {@code gatherCapabilities} 第二次调用会整份替换，
     * 模组在构造期显式调一次、我们在首次查询时再兜一次，属于合法形态；把它做成失败就是误杀。
     */
    @SuppressWarnings("unchecked")
    /**
     * 上游 {@code CapabilityProvider#gatherCapabilities(Supplier)}：父容器**延迟到收集那一刻**才取。
     *
     * <p>为什么不能折叠成 {@code gatherCapabilities(parent.get())} 的语义差：物品栈的父容器要等
     * {@code getItem()} 才知道是谁，构造期求值只能得到 null——上游为此专门留了这个重载，模组也按它写
     * （{@code super.gatherCapabilities(stack::getItem)}）。折成即时求值会在运行期悄悄少一层父能力，
     * 而症状是「某个附着的查询偶尔为空」，比抛异常难查得多。
     */
    protected final void gatherCapabilities(java.util.function.Supplier<? extends ICapabilityProvider> parent) {
        gatherCapabilities(parent == null ? null : parent.get());
    }

    protected final void gatherCapabilities(ICapabilityProvider parent) {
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

    /**
     * 首次用到时才收集。
     *
     * <p>为什么不放在构造期：{@code ItemStack} 每帧被造上万次，构造期派发 {@code AttachCapabilitiesEvent}
     * 会把每一次 new 都变成一次总线派发，而且监听者一旦在回调里再 new 一个就是递归。
     * 上游对 {@code ItemStack} 用的也是延迟形态（{@code CapabilityProvider.AsField(isLazy=true)}），
     * 这里把这个延迟用在四个换过超类的原版类上。
     *
     * <p>递归：挂载监听者在回调里回头查同一个对象时，返回空而不是再进去一遍——
     * 再进去就是无限递归，栈会指向模组的监听器。
     */
    private Map<class_2960, ICapabilityProvider> attached() {
        if (attached != null) {
            return attached;
        }
        if (gathering) {
            return Map.of();
        }
        gathering = true;
        try {
            gatherCapabilities((ICapabilityProvider) null);
        } finally {
            gathering = false;
        }
        return attached;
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
        Map<class_2960, ICapabilityProvider> current = attached();
        if (!valid) {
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

    /**
     * 成批失效：模组能力的失效器由这里递归调下去。
     *
     * <p><b>它不是死代码</b>：仓内没有调用点是对的——上游由补丁后的原版类（{@code Entity#remove}、
     * {@code ItemStack#setCount}）调用，模组也经 {@link ICapabilityProviderImpl} 自己调。
     * 这两个调用方在我们这里分别落在「没有补丁面」与「模组字节经注入调用」两侧，
     * **所以审计器把它报成 {@code [unconsumed]} 是误报，不许按死代码删掉。**
     */
    @Override
    public void invalidateCaps() {
        for (ICapabilityProvider candidate : attached().values()) {
            if (candidate instanceof ICapabilityProviderImpl<?> nested) {
                nested.invalidateCaps();
            }
        }
        valid = false;
    }

    @Override
    public void reviveCaps() {
        for (ICapabilityProvider candidate : attached().values()) {
            if (candidate instanceof ICapabilityProviderImpl<?> nested) {
                nested.reviveCaps();
            }
        }
        valid = true;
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

}
