package net.fabricmc.fabric.api.client.screen.v1;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_310;
import net.minecraft.class_332;
import net.minecraft.class_437;

/**
 * 上游 {@code fabric-screen-api-v1 2.0.8+1802ada577}（Minecraft 1.20.1）的 {@code ScreenEvents}。
 *
 * <p><b>依据</b>：{@code fabric-screen-api-v1-2.0.8+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}：{@code final class}、私有构造器、两个全局静态 {@code Event} 字段
 * （{@code BEFORE_INIT}、{@code AFTER_INIT}）、五个按屏静态方法
 * （{@code remove}、{@code beforeRender}、{@code afterRender}、{@code beforeTick}、{@code afterTick}）、
 * 七个嵌套接口。
 *
 * <h2>对齐情况：七个成员全部实现，无抛</h2>
 *
 * <ul>
 *   <li>{@code BEFORE_INIT} / {@code AFTER_INIT}——全局事件，签名与聚合语义照上游字节码
 *       （{@code beforeInit(client, screen, width, height)} / {@code afterInit(client, screen, width, height)}，
 *       数组顺序、不提前结束）。</li>
 *   <li>五个按屏方法——上游把每屏的事件对象<b>挂在屏幕实例上</b>（{@code ScreenExtensions}，由 mixin 加进
 *       {@code Screen}）。我们改不了原版字节码，所以用 {@code WeakHashMap} 按<b>屏幕实例</b>存同一组事件对象：
 *       同一个屏幕每次拿到的都是同一个 {@link Event} 实例（上游的同一性判据），屏幕可回收时条目自动消失
 *       （上游那层是屏幕自带的字段，同样是随屏幕走的）。这是「同一个语义换个承载」，不是假实现。</li>
 * </ul>
 *
 * <h2>派发现状（不藏）</h2>
 *
 * <p>宿主没有 GUI（{@code ClientHooks#headless()} 恒为真），没有任何代码调用这些事件的 {@code invoker()}：
 * 模组注册的屏幕回调不会执行。这一条进「本次加载我们放弃了什么」，不伪装成「注册了就会画」。
 */
public final class ScreenEvents {

    /** 每屏事件组：与上游挂在屏幕上的那一组字段一一对应。 */
    private static final Map<class_437, PerScreen> PER_SCREEN =
            Collections.synchronizedMap(new WeakHashMap<>());

    private ScreenEvents() {
    }

    /** 任意屏幕初始化之前（全局）。 */
    public static final Event<BeforeInit> BEFORE_INIT = EventFactory.createArrayBacked(BeforeInit.class,
            listeners -> (client, screen, width, height) -> {
                for (BeforeInit listener : listeners) {
                    listener.beforeInit(client, screen, width, height);
                }
            });

    /** 任意屏幕初始化之后（全局）。 */
    public static final Event<AfterInit> AFTER_INIT = EventFactory.createArrayBacked(AfterInit.class,
            listeners -> (client, screen, width, height) -> {
                for (AfterInit listener : listeners) {
                    listener.afterInit(client, screen, width, height);
                }
            });

    /** 这个屏幕被移除时。 */
    public static Event<Remove> remove(class_437 screen) {
        return perScreen(screen).remove;
    }

    /** 这个屏幕每次绘制之前。 */
    public static Event<BeforeRender> beforeRender(class_437 screen) {
        return perScreen(screen).beforeRender;
    }

    /** 这个屏幕每次绘制之后。 */
    public static Event<AfterRender> afterRender(class_437 screen) {
        return perScreen(screen).afterRender;
    }

    /** 这个屏幕每次 tick 之前。 */
    public static Event<BeforeTick> beforeTick(class_437 screen) {
        return perScreen(screen).beforeTick;
    }

    /** 这个屏幕每次 tick 之后。 */
    public static Event<AfterTick> afterTick(class_437 screen) {
        return perScreen(screen).afterTick;
    }

    /** 取（或建）这个屏幕的事件组：同一实例只建一次，屏幕可回收时随之释放。 */
    private static PerScreen perScreen(class_437 screen) {
        Objects.requireNonNull(screen, "screen");
        synchronized (PER_SCREEN) {
            return PER_SCREEN.computeIfAbsent(screen, unused -> new PerScreen());
        }
    }

    /** 一个屏幕自己的五个事件：上游形态是屏幕上的五个字段（{@code ScreenExtensions}）。 */
    private static final class PerScreen {

        private final Event<Remove> remove = EventFactory.createArrayBacked(Remove.class, listeners -> screen -> {
            for (Remove listener : listeners) {
                listener.onRemove(screen);
            }
        });

        private final Event<BeforeRender> beforeRender =
                EventFactory.createArrayBacked(BeforeRender.class, listeners -> (screen, matrices, mouseX, mouseY,
                        tickDelta) -> {
                    for (BeforeRender listener : listeners) {
                        listener.beforeRender(screen, matrices, mouseX, mouseY, tickDelta);
                    }
                });

        private final Event<AfterRender> afterRender =
                EventFactory.createArrayBacked(AfterRender.class, listeners -> (screen, matrices, mouseX, mouseY,
                        tickDelta) -> {
                    for (AfterRender listener : listeners) {
                        listener.afterRender(screen, matrices, mouseX, mouseY, tickDelta);
                    }
                });

        private final Event<BeforeTick> beforeTick =
                EventFactory.createArrayBacked(BeforeTick.class, listeners -> screen -> {
                    for (BeforeTick listener : listeners) {
                        listener.beforeTick(screen);
                    }
                });

        private final Event<AfterTick> afterTick =
                EventFactory.createArrayBacked(AfterTick.class, listeners -> screen -> {
                    for (AfterTick listener : listeners) {
                        listener.afterTick(screen);
                    }
                });
    }

    /** 屏幕初始化之前。 */
    public interface BeforeInit {

        void beforeInit(class_310 client, class_437 screen, int width, int height);
    }

    /** 屏幕初始化之后。 */
    public interface AfterInit {

        void afterInit(class_310 client, class_437 screen, int width, int height);
    }

    /** 屏幕绘制之前。 */
    public interface BeforeRender {

        void beforeRender(class_437 screen, class_332 matrices, int mouseX, int mouseY, float tickDelta);
    }

    /** 屏幕绘制之后。 */
    public interface AfterRender {

        void afterRender(class_437 screen, class_332 matrices, int mouseX, int mouseY, float tickDelta);
    }

    /** 屏幕 tick 之前。 */
    public interface BeforeTick {

        void beforeTick(class_437 screen);
    }

    /** 屏幕 tick 之后。 */
    public interface AfterTick {

        void afterTick(class_437 screen);
    }

    /** 屏幕被移除。 */
    public interface Remove {

        void onRemove(class_437 screen);
    }
}
