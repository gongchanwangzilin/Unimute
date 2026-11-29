package dev.unimute.host;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Forge 侧事件总线的落点：{@code FMLJavaModLoadingContext.get().getModEventBus()} 与
 * {@code MinecraftForge.EVENT_BUS} 拿到的总线都汇总到这里。
 *
 * <p>模组把监听器对象或 {@code Consumer} 交给它，我们记下「谁交了、什么形态、什么优先级」——这一步必须真实发生，
 * 否则 Forge 模组的构造器会以一个假总线跑起来。但 Forge 的事件类型（{@code net.minecraftforge.event.*}）
 * 在我们的宿主里还不存在，因此这些监听器<b>暂时派发不到</b>；这个事实以缺口形式出现在加载报告里，
 * 而不是被静默接受。
 *
 * <p>两种形态分开记：{@code Consumer} 形态是上游 {@code bus.addListener(this::onSetup)} 那种写法，
 * 与「按注解登记对象」在报告里要能区分——把它们并成一条，玩家看到的就是「我登记了但没生效，看不出为什么」。
 */
public final class ForgeBusBridge {

    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    /** 一条交到 Forge 总线上的监听器：形态 + 类名 + 我们没能派发它的理由。 */
    public record Listener(String form, String className, String reason) {

        public String line() {
            return "forge-bus listener=" + className + " form=" + form + " " + reason;
        }
    }

    private static final String UNDISPATCHED =
            "Forge 事件类型尚未在宿主内实现，监听器已登记但派发不到（能力缺口）";

    private ForgeBusBridge() {}

    /** 由垫片字节码调用：所有 {@code addListener}/{@code register} 的重载都汇总到这里。 */
    public static void addListener(Object listener) {
        if (listener == null) {
            LISTENERS.add(new Listener("object", "<null>", "listen=null：模组把 null 交给了事件总线"));
            return;
        }
        if (listener instanceof Object[] many) {
            for (Object each : many) {
                addListener(each);
            }
            return;
        }
        LISTENERS.add(new Listener(formOf(listener), listener.getClass().getName(), UNDISPATCHED));
    }

    /**
     * 带优先级的监听器：优先级按<b>名字</b>传进来，不按类型。
     *
     * <p>为什么是字符串：{@code net.minecraftforge.**} 由宿主加载器独占定义，而本类由创建加载器的那个加载器
     * 解析——两边的 {@code EventPriority} 不是同一个 {@code Class}。跨这条边界递类型对象，
     * 运行期就是一个 {@code NoSuchMethodError}；递名字则永远成立，报告里也一样看得懂。
     */
    public static void addListener(String priority, Object listener) {
        if (listener == null) {
            LISTENERS.add(new Listener("consumer@" + priority, "<null>", "listen=null：模组把 null 交给了事件总线"));
            return;
        }
        LISTENERS.add(new Listener(
                "consumer@" + priority, listener.getClass().getName(), UNDISPATCHED));
    }

    /** 注销：按对象身份摘掉与它相关的登记项（{@code Consumer} 的 lambda 与注解对象走同一张表）。 */
    public static void removeListener(Object listener) {
        if (listener == null) {
            LISTENERS.add(new Listener("object", "<null>", "unregister(null)：模组把 null 交给了事件总线"));
            return;
        }
        LISTENERS.removeIf(entry -> entry.className().equals(listener.getClass().getName()));
    }

    private static String formOf(Object listener) {
        for (Class<?> implemented : listener.getClass().getInterfaces()) {
            if ("java.util.function.Consumer".equals(implemented.getName())) {
                return "consumer";
            }
        }
        return "object";
    }

    /** 已登记但派发不到的监听器，按登记顺序。 */
    public static List<Listener> listeners() {
        return List.copyOf(new ArrayList<>(LISTENERS));
    }

    /** 一次加载开始前清空，避免上一个模组/上一次运行的监听器混进这一次的报告。 */
    public static void reset() {
        LISTENERS.clear();
    }
}
