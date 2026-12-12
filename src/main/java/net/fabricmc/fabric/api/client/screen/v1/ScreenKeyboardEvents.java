package net.fabricmc.fabric.api.client.screen.v1;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_437;

/**
 * 上游 {@code fabric-screen-api-v1 2.0.8+1802ada577}（Minecraft 1.20.1）的 {@code ScreenKeyboardEvents}。
 *
 * <p><b>依据</b>：{@code fabric-screen-api-v1-2.0.8+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}（含 {@code impl/client/screen/ScreenEventFactory} 的聚合 lambda 字节码）：
 * 六个按屏静态方法、六个嵌套接口，六个事件都是「按屏幕实例取」的。
 *
 * <h2>对齐情况：六个成员全部实现，无抛</h2>
 *
 * <p>每个方法都先 {@code requireNonNull(screen, "Screen cannot be null")}（上游原文），再返回该屏幕自己的事件实例。
 *
 * <ul>
 *   <li>{@code allowKeyPress} / {@code allowKeyRelease}——<b>返回 boolean</b>，聚合语义按上游字节码：
 *       <b>按注册顺序逐个调用，任一个返回 false 立即整体返回 false，全部通过才返回 true</b>
 *       （{@code ScreenEventFactory} 的 lambda 里是 {@code ifne → iconst_0/ireturn} 早退）。
 *       这一条决定了「模组拦键」的语义，写成「全部调用、最后一个说了算」就会让先注册的模组失效。</li>
 *   <li>{@code beforeKeyPress} / {@code afterKeyPress} / {@code beforeKeyRelease} / {@code afterKeyRelease}
 *       ——void，数组顺序全部调用，不提前结束。</li>
 * </ul>
 *
 * <p><b>承载</b>：上游把每屏事件对象挂在屏幕实例上（{@code ScreenExtensions}，mixin 加进 {@code Screen}）。
 * 我们改不了原版字节码，用 {@code WeakHashMap} 按屏幕实例承载：同一屏幕每次拿到同一个 {@link Event}
 * 实例（上游的同一性判据成立），屏幕可回收时条目随之消失。
 *
 * <h2>派发现状（不藏）</h2>
 *
 * <p>宿主没有 GUI，没有任何代码调用这些事件的 {@code invoker()}：模组注册的键盘回调不会执行。
 */
public final class ScreenKeyboardEvents {

    /** 每屏的六个事件：与上游挂在屏幕上的那一组字段一一对应。 */
    private static final Map<class_437, PerScreen> PER_SCREEN =
            Collections.synchronizedMap(new WeakHashMap<>());

    private ScreenKeyboardEvents() {
    }

    /** 这个屏幕允不允许这次按键。 */
    public static Event<AllowKeyPress> allowKeyPress(class_437 screen) {
        return perScreen(screen).allowKeyPress;
    }

    /** 这个屏幕的按键处理之前。 */
    public static Event<BeforeKeyPress> beforeKeyPress(class_437 screen) {
        return perScreen(screen).beforeKeyPress;
    }

    /** 这个屏幕的按键处理之后。 */
    public static Event<AfterKeyPress> afterKeyPress(class_437 screen) {
        return perScreen(screen).afterKeyPress;
    }

    /** 这个屏幕允不允许这次松键。 */
    public static Event<AllowKeyRelease> allowKeyRelease(class_437 screen) {
        return perScreen(screen).allowKeyRelease;
    }

    /** 这个屏幕的松键处理之前。 */
    public static Event<BeforeKeyRelease> beforeKeyRelease(class_437 screen) {
        return perScreen(screen).beforeKeyRelease;
    }

    /** 这个屏幕的松键处理之后。 */
    public static Event<AfterKeyRelease> afterKeyRelease(class_437 screen) {
        return perScreen(screen).afterKeyRelease;
    }

    /** 取（或建）这个屏幕的事件组：同一实例只建一次。 */
    private static PerScreen perScreen(class_437 screen) {
        Objects.requireNonNull(screen, "Screen cannot be null");
        synchronized (PER_SCREEN) {
            return PER_SCREEN.computeIfAbsent(screen, unused -> new PerScreen());
        }
    }

    /** 一个屏幕自己的六个键盘事件。 */
    private static final class PerScreen {

        private final Event<AllowKeyPress> allowKeyPress =
                EventFactory.createArrayBacked(AllowKeyPress.class, listeners -> (screen, keyCode, scanCode,
                        modifiers) -> {
                    for (AllowKeyPress listener : listeners) {
                        if (!listener.allowKeyPress(screen, keyCode, scanCode, modifiers)) {
                            return false;
                        }
                    }
                    return true;
                });

        private final Event<BeforeKeyPress> beforeKeyPress =
                EventFactory.createArrayBacked(BeforeKeyPress.class, listeners -> (screen, keyCode, scanCode,
                        modifiers) -> {
                    for (BeforeKeyPress listener : listeners) {
                        listener.beforeKeyPress(screen, keyCode, scanCode, modifiers);
                    }
                });

        private final Event<AfterKeyPress> afterKeyPress =
                EventFactory.createArrayBacked(AfterKeyPress.class, listeners -> (screen, keyCode, scanCode,
                        modifiers) -> {
                    for (AfterKeyPress listener : listeners) {
                        listener.afterKeyPress(screen, keyCode, scanCode, modifiers);
                    }
                });

        private final Event<AllowKeyRelease> allowKeyRelease =
                EventFactory.createArrayBacked(AllowKeyRelease.class, listeners -> (screen, keyCode, scanCode,
                        modifiers) -> {
                    for (AllowKeyRelease listener : listeners) {
                        if (!listener.allowKeyRelease(screen, keyCode, scanCode, modifiers)) {
                            return false;
                        }
                    }
                    return true;
                });

        private final Event<BeforeKeyRelease> beforeKeyRelease =
                EventFactory.createArrayBacked(BeforeKeyRelease.class, listeners -> (screen, keyCode, scanCode,
                        modifiers) -> {
                    for (BeforeKeyRelease listener : listeners) {
                        listener.beforeKeyRelease(screen, keyCode, scanCode, modifiers);
                    }
                });

        private final Event<AfterKeyRelease> afterKeyRelease =
                EventFactory.createArrayBacked(AfterKeyRelease.class, listeners -> (screen, keyCode, scanCode,
                        modifiers) -> {
                    for (AfterKeyRelease listener : listeners) {
                        listener.afterKeyRelease(screen, keyCode, scanCode, modifiers);
                    }
                });
    }

    /** 允不允许这次按键：任一监听器返回 false 即整体 false。 */
    public interface AllowKeyPress {

        boolean allowKeyPress(class_437 screen, int keyCode, int scanCode, int modifiers);
    }

    /** 按键处理之前。 */
    public interface BeforeKeyPress {

        void beforeKeyPress(class_437 screen, int keyCode, int scanCode, int modifiers);
    }

    /** 按键处理之后。 */
    public interface AfterKeyPress {

        void afterKeyPress(class_437 screen, int keyCode, int scanCode, int modifiers);
    }

    /** 允不允许这次松键：任一监听器返回 false 即整体 false。 */
    public interface AllowKeyRelease {

        boolean allowKeyRelease(class_437 screen, int keyCode, int scanCode, int modifiers);
    }

    /** 松键处理之前。 */
    public interface BeforeKeyRelease {

        void beforeKeyRelease(class_437 screen, int keyCode, int scanCode, int modifiers);
    }

    /** 松键处理之后。 */
    public interface AfterKeyRelease {

        void afterKeyRelease(class_437 screen, int keyCode, int scanCode, int modifiers);
    }
}
