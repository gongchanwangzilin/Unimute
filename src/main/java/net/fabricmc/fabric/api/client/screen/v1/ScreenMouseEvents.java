package net.fabricmc.fabric.api.client.screen.v1;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_437;

/**
 * 上游 {@code fabric-screen-api-v1 2.0.8+1802ada577}（Minecraft 1.20.1）的 {@code ScreenMouseEvents}。
 *
 * <p><b>依据</b>：{@code fabric-screen-api-v1-2.0.8+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}（含 {@code impl/client/screen/ScreenEventFactory} 的聚合 lambda 字节码）：
 * 九个按屏静态方法、九个嵌套接口。
 *
 * <h2>对齐情况：九个成员全部实现，无抛</h2>
 *
 * <p>每个方法先 {@code requireNonNull(screen, "Screen cannot be null")}（上游原文），再返回该屏幕自己的事件实例。
 *
 * <ul>
 *   <li>{@code allowMouseClick} / {@code allowMouseRelease} / {@code allowMouseScroll}——<b>返回 boolean</b>，
 *       聚合语义按上游字节码：<b>按注册顺序逐个调用，任一个返回 false 立即整体返回 false，全部通过才返回 true</b>。
 *       做成「全部调用、最后一个说了算」会让先注册的模组拦不住点击。</li>
 *   <li>六个 {@code before*} / {@code after*}——void，数组顺序全部调用，不提前结束。</li>
 * </ul>
 *
 * <p><b>承载</b>：上游把每屏事件对象挂在屏幕实例上（{@code ScreenExtensions}）。我们改不了原版字节码，
 * 用 {@code WeakHashMap} 按屏幕实例承载：同一屏幕每次拿到同一个 {@link Event} 实例，屏幕可回收时条目消失。
 *
 * <h2>派发现状（不藏）</h2>
 *
 * <p>宿主没有 GUI，没有任何代码调用这些事件的 {@code invoker()}：模组注册的鼠标回调不会执行。
 */
public final class ScreenMouseEvents {

    /** 每屏的九个事件：与上游挂在屏幕上的那一组字段一一对应。 */
    private static final Map<class_437, PerScreen> PER_SCREEN =
            Collections.synchronizedMap(new WeakHashMap<>());

    private ScreenMouseEvents() {
    }

    /** 这个屏幕允不允许这次点击。 */
    public static Event<AllowMouseClick> allowMouseClick(class_437 screen) {
        return perScreen(screen).allowMouseClick;
    }

    /** 这个屏幕的点击处理之前。 */
    public static Event<BeforeMouseClick> beforeMouseClick(class_437 screen) {
        return perScreen(screen).beforeMouseClick;
    }

    /** 这个屏幕的点击处理之后。 */
    public static Event<AfterMouseClick> afterMouseClick(class_437 screen) {
        return perScreen(screen).afterMouseClick;
    }

    /** 这个屏幕允不允许这次松开。 */
    public static Event<AllowMouseRelease> allowMouseRelease(class_437 screen) {
        return perScreen(screen).allowMouseRelease;
    }

    /** 这个屏幕的松开处理之前。 */
    public static Event<BeforeMouseRelease> beforeMouseRelease(class_437 screen) {
        return perScreen(screen).beforeMouseRelease;
    }

    /** 这个屏幕的松开处理之后。 */
    public static Event<AfterMouseRelease> afterMouseRelease(class_437 screen) {
        return perScreen(screen).afterMouseRelease;
    }

    /** 这个屏幕允不允许这次滚轮。 */
    public static Event<AllowMouseScroll> allowMouseScroll(class_437 screen) {
        return perScreen(screen).allowMouseScroll;
    }

    /** 这个屏幕的滚轮处理之前。 */
    public static Event<BeforeMouseScroll> beforeMouseScroll(class_437 screen) {
        return perScreen(screen).beforeMouseScroll;
    }

    /** 这个屏幕的滚轮处理之后。 */
    public static Event<AfterMouseScroll> afterMouseScroll(class_437 screen) {
        return perScreen(screen).afterMouseScroll;
    }

    /** 取（或建）这个屏幕的事件组：同一实例只建一次。 */
    private static PerScreen perScreen(class_437 screen) {
        Objects.requireNonNull(screen, "Screen cannot be null");
        synchronized (PER_SCREEN) {
            return PER_SCREEN.computeIfAbsent(screen, unused -> new PerScreen());
        }
    }

    /** 一个屏幕自己的九个鼠标事件。 */
    private static final class PerScreen {

        private final Event<AllowMouseClick> allowMouseClick =
                EventFactory.createArrayBacked(AllowMouseClick.class, listeners -> (screen, mouseX, mouseY, button) -> {
                    for (AllowMouseClick listener : listeners) {
                        if (!listener.allowMouseClick(screen, mouseX, mouseY, button)) {
                            return false;
                        }
                    }
                    return true;
                });

        private final Event<BeforeMouseClick> beforeMouseClick =
                EventFactory.createArrayBacked(BeforeMouseClick.class, listeners -> (screen, mouseX, mouseY, button) -> {
                    for (BeforeMouseClick listener : listeners) {
                        listener.beforeMouseClick(screen, mouseX, mouseY, button);
                    }
                });

        private final Event<AfterMouseClick> afterMouseClick =
                EventFactory.createArrayBacked(AfterMouseClick.class, listeners -> (screen, mouseX, mouseY, button) -> {
                    for (AfterMouseClick listener : listeners) {
                        listener.afterMouseClick(screen, mouseX, mouseY, button);
                    }
                });

        private final Event<AllowMouseRelease> allowMouseRelease =
                EventFactory.createArrayBacked(AllowMouseRelease.class, listeners -> (screen, mouseX, mouseY,
                        button) -> {
                    for (AllowMouseRelease listener : listeners) {
                        if (!listener.allowMouseRelease(screen, mouseX, mouseY, button)) {
                            return false;
                        }
                    }
                    return true;
                });

        private final Event<BeforeMouseRelease> beforeMouseRelease =
                EventFactory.createArrayBacked(BeforeMouseRelease.class, listeners -> (screen, mouseX, mouseY,
                        button) -> {
                    for (BeforeMouseRelease listener : listeners) {
                        listener.beforeMouseRelease(screen, mouseX, mouseY, button);
                    }
                });

        private final Event<AfterMouseRelease> afterMouseRelease =
                EventFactory.createArrayBacked(AfterMouseRelease.class, listeners -> (screen, mouseX, mouseY,
                        button) -> {
                    for (AfterMouseRelease listener : listeners) {
                        listener.afterMouseRelease(screen, mouseX, mouseY, button);
                    }
                });

        private final Event<AllowMouseScroll> allowMouseScroll =
                EventFactory.createArrayBacked(AllowMouseScroll.class, listeners -> (screen, mouseX, mouseY,
                        horizontalAmount, verticalAmount) -> {
                    for (AllowMouseScroll listener : listeners) {
                        if (!listener.allowMouseScroll(screen, mouseX, mouseY, horizontalAmount, verticalAmount)) {
                            return false;
                        }
                    }
                    return true;
                });

        private final Event<BeforeMouseScroll> beforeMouseScroll =
                EventFactory.createArrayBacked(BeforeMouseScroll.class, listeners -> (screen, mouseX, mouseY,
                        horizontalAmount, verticalAmount) -> {
                    for (BeforeMouseScroll listener : listeners) {
                        listener.beforeMouseScroll(screen, mouseX, mouseY, horizontalAmount, verticalAmount);
                    }
                });

        private final Event<AfterMouseScroll> afterMouseScroll =
                EventFactory.createArrayBacked(AfterMouseScroll.class, listeners -> (screen, mouseX, mouseY,
                        horizontalAmount, verticalAmount) -> {
                    for (AfterMouseScroll listener : listeners) {
                        listener.afterMouseScroll(screen, mouseX, mouseY, horizontalAmount, verticalAmount);
                    }
                });
    }

    /** 允不允许这次点击：任一监听器返回 false 即整体 false。 */
    public interface AllowMouseClick {

        boolean allowMouseClick(class_437 screen, double mouseX, double mouseY, int button);
    }

    /** 点击处理之前。 */
    public interface BeforeMouseClick {

        void beforeMouseClick(class_437 screen, double mouseX, double mouseY, int button);
    }

    /** 点击处理之后。 */
    public interface AfterMouseClick {

        void afterMouseClick(class_437 screen, double mouseX, double mouseY, int button);
    }

    /** 允不允许这次松开：任一监听器返回 false 即整体 false。 */
    public interface AllowMouseRelease {

        boolean allowMouseRelease(class_437 screen, double mouseX, double mouseY, int button);
    }

    /** 松开处理之前。 */
    public interface BeforeMouseRelease {

        void beforeMouseRelease(class_437 screen, double mouseX, double mouseY, int button);
    }

    /** 松开处理之后。 */
    public interface AfterMouseRelease {

        void afterMouseRelease(class_437 screen, double mouseX, double mouseY, int button);
    }

    /** 允不允许这次滚轮：任一监听器返回 false 即整体 false。 */
    public interface AllowMouseScroll {

        boolean allowMouseScroll(class_437 screen, double mouseX, double mouseY, double horizontalAmount,
                double verticalAmount);
    }

    /** 滚轮处理之前。 */
    public interface BeforeMouseScroll {

        void beforeMouseScroll(class_437 screen, double mouseX, double mouseY, double horizontalAmount,
                double verticalAmount);
    }

    /** 滚轮处理之后。 */
    public interface AfterMouseScroll {

        void afterMouseScroll(class_437 screen, double mouseX, double mouseY, double horizontalAmount,
                double verticalAmount);
    }
}
