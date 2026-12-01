package net.minecraftforge.fml;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.fml.event.IModBusEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

/**
 * 加载器总控（对标 Forge 47.4.28 {@code net.minecraftforge.fml.ModLoader}）。
 *
 * <p>上游 javap 里有 {@code get()}、{@code isLoadingStateValid()}、{@code isDataGenRunning()}、
 * {@code postEvent(T)}、{@code postEventWithWrapInModOrder(T, BiConsumer, BiConsumer)}、
 * {@code addWarning(ModLoadingWarning)}，以及 {@code gatherAndInitializeMods/loadMods/finishMods}
 * 这三个「驱动整条加载链」的方法。**这条垫片只做模组会调的那几项**：驱动三件套是加载器自己的职责，
 * 我们有自己的阶段机，声明它们等于给模组一个假的入口。
 *
 * <p><b>语义依据（javap 逐条）</b>：
 * <ul>
 *   <li>{@code get()} 与 {@code isLoadingStateValid()} 是 {@code static}——上游也是 static，
 *       写成实例方法会让 {@code INVOKESTATIC} 直接链接失败。</li>
 *   <li>{@code postEvent} 是<b>实例方法</b>且泛型带上界 {@code T extends Event & IModBusEvent}。
 *       上界不是装饰：它说明这些事件走的是<b>模组总线</b>，不是 {@code MinecraftForge.EVENT_BUS}。
 *       我们照此路由到 {@link FMLJavaModLoadingContext#getModEventBus()}。</li>
 *   <li>{@code isDataGenRunning()} 在我们这儿恒为 {@code false}：我们不做数据生成。
 *       返回 {@code true} 会让模组走进「只生成 JSON」的分支，那才是真错。</li>
 * </ul>
 *
 * <p><b>未实现（响亮失败，不静默）</b>：{@code postEventWithWrapInModOrder} 的语义是
 * 「按模组顺序，每个模组的监听者执行前后各调一次 pre/post 消费者」。要实现它，总线必须知道
 * <b>哪个监听者属于哪个模组</b>；我们的 {@code ForgeEventBus} 只按事件类型派发，没有归属信息。
 * 静默退化成「直接 post」会让 Placebo 那类模组以为自己拿到了逐模组包装（它用这个按需跳过别人的监听者），
 * 所以这里抛 {@link UnsupportedOperationException}——缺功能要响，不要装作有。
 * 接缝需求已登记在 {@code handoffs/UNIM-80-forgehooks-seam-requests.md}。
 */
public final class ModLoader {

    private static final ModLoader INSTANCE = new ModLoader();

    /** 加载期警告。上游把它们收进崩溃报告；我们收在这里，供启动摘要「本次放弃了什么」消费。 */
    private final List<ModLoadingWarning> warnings = new CopyOnWriteArrayList<>();

    private ModLoader() {
    }

    /** 上游 {@code public static ModLoader get()}。 */
    public static ModLoader get() {
        return INSTANCE;
    }

    /**
     * 上游语义：加载状态是否有效（有没有 {@code ModLoadingException}）。
     * 我们只在制品被拒时才会走到加载，所以进了这段就是有效。
     */
    public static boolean isLoadingStateValid() {
        return true;
    }

    /** 上游 {@code public static boolean isDataGenRunning()}；我们不做数据生成，恒 {@code false}。 */
    public static boolean isDataGenRunning() {
        return false;
    }

    /** 把模组总线事件派发出去。上界 {@code IModBusEvent} 保证只走模组总线。 */
    public <T extends Event & IModBusEvent> void postEvent(T event) {
        FMLJavaModLoadingContext.get().getModEventBus().post(event);
    }

    /** 记一条加载期警告；消费方是启动摘要（见 {@link #getWarnings()}）。 */
    public void addWarning(ModLoadingWarning warning) {
        warnings.add(warning);
    }

    /**
     * 本次加载记下的全部警告。<b>本成员是我们的补充</b>（上游没有 getter，它直接写进崩溃报告）；
     * 加它是因为没有读方的警告等于没记——启动摘要要能把它们念出来。
     */
    public List<ModLoadingWarning> getWarnings() {
        return List.copyOf(warnings);
    }

    /**
     * 上游语义见类注释。<b>这里必定抛</b>：我们的总线没有「监听者属于哪个模组」的归属信息，
     * 无法在逐模组粒度上包 pre/post。
     */
    public <T extends Event & IModBusEvent> void postEventWithWrapInModOrder(
            T event, BiConsumer<ModContainer, T> pre, BiConsumer<ModContainer, T> post) {
        throw new UnsupportedOperationException(
                "ModLoader.postEventWithWrapInModOrder: 我们的总线不记录监听者的模组归属，无法在逐模组粒度包装 pre/post；"
                        + "事件类型 " + event.getClass().getName());
    }
}
