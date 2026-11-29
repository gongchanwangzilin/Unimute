package dev.unimute.host;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Forge 侧事件总线的落点：{@code FMLJavaModLoadingContext.get().getModEventBus()} 拿到的就是这条总线。
 *
 * <p>模组把监听器对象交给它，我们记下「谁交了、什么类型的对象」——这一步必须真实发生，否则
 * Forge 模组的构造器会以一个假总线跑起来。但 Forge 的事件类型（{@code net.minecraftforge.event.*}）
 * 在我们的宿主里还不存在，因此这些监听器<b>暂时派发不到</b>；这个事实以缺口形式出现在加载报告里，
 * 而不是被静默接受。
 */
public final class ForgeBusBridge {

    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    /** 一条交到 Forge 总线上的监听器：类名 + 我们没能派发它的理由。 */
    public record Listener(String className, String reason) {

        public String line() {
            return "forge-bus listener=" + className + " " + reason;
        }
    }

    private ForgeBusBridge() {}

    /** 由垫片字节码调用：{@code addListener(...)} 的所有重载都汇总到这里。 */
    public static void addListener(Object listener) {
        if (listener == null) {
            LISTENERS.add(new Listener("<null>", "listen=null：模组把 null 交给了事件总线"));
            return;
        }
        if (listener instanceof Object[] many) {
            for (Object each : many) {
                addListener(each);
            }
            return;
        }
        LISTENERS.add(new Listener(
                listener.getClass().getName(),
                "Forge 事件类型尚未在宿主内实现，监听器已登记但派发不到（能力缺口）"));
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
