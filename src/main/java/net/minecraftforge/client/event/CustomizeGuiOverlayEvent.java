package net.minecraftforge.client.event;

import java.util.ArrayList;
import java.util.Objects;
import net.minecraft.class_1041;
import net.minecraft.class_332;
import net.minecraft.class_345;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.CustomizeGuiOverlayEvent}
 *
 * <p>调试屏文本定制（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.event.CustomizeGuiOverlayEvent} 与其 {@code DebugText} 子类）。
 *
 * <p>上游形状（{@code javap} 原文）：基类抽象，构造函数 {@code (Window, GuiGraphics, float)} 与三个访问器；
 * 子类 {@code DebugText} 多两个 {@code ArrayList<String>}（左/右两栏），访问器 {@code getLeft()}/{@code getRight()}
 * 返回**那个 ArrayList 本身**（模组往里 add 行），所以这里不返回拷贝——返回拷贝会让模组加的行消失，
 * 而它自己看不到任何失败。
 *
 * <p>{@code Window} / {@code GuiGraphics} 用 intermediary 名（{@code class_1041} / {@code class_332}），
 * 那是模组字节码描述符里的名字。
 *
 * <p><b>本轮补齐</b>：{@link BossEventProgress}（上游 {@code CustomizeGuiOverlayEvent.BossEventProgress}）——
 * 成员名、描述符、{@code @Cancelable} 与上游逐个核对。上游还有一个 {@code Chat} 嵌套类，本轮不在交付清单内，
 * **未实现**（模组登记它时得到 {@code NoClassDefFoundError}，不是被静默忽略）。
 */
public abstract class CustomizeGuiOverlayEvent extends Event {

    private final class_1041 window;
    private final class_332 guiGraphics;
    private final float partialTick;

    protected CustomizeGuiOverlayEvent(class_1041 window, class_332 guiGraphics, float partialTick) {
        this.window = Objects.requireNonNull(window, "window");
        this.guiGraphics = Objects.requireNonNull(guiGraphics, "guiGraphics");
        this.partialTick = partialTick;
    }

    public class_1041 getWindow() {
        return window;
    }

    public class_332 getGuiGraphics() {
        return guiGraphics;
    }

    public float getPartialTick() {
        return partialTick;
    }

    /** F3 调试屏的左右两栏：模组往里 add 一行就是它的全部用法。 */
    public static class DebugText extends CustomizeGuiOverlayEvent {

        private final ArrayList<String> left;
        private final ArrayList<String> right;

        public DebugText(class_1041 window, class_332 guiGraphics, float partialTick,
                ArrayList<String> left, ArrayList<String> right) {
            super(window, guiGraphics, partialTick);
            this.left = Objects.requireNonNull(left, "left");
            this.right = Objects.requireNonNull(right, "right");
        }

        public ArrayList<String> getLeft() {
            return left;
        }

        public ArrayList<String> getRight() {
            return right;
        }
    }

    /**
     * 某一条 Boss 血条被画之前。
     *
     * <p>上游成员：构造器 {@code (Window, GuiGraphics, float, LerpingBossEvent, int, int, int)}、
     * {@code getBossEvent()}、{@code getX()}、{@code getY()}、{@code getIncrement()}、
     * {@code setIncrement(int)}；类上 {@code @Cancelable}（取消则这条血条不画）。
     *
     * <p><b>已实现</b>：上面六个方法全部按上游语义实现。{@code setIncrement} 改的是「画下一条血条之前
     * 的 Y 偏移」——模组靠它把自己的条排进血条队列；只读不改会让模组插的条叠在别的条上。
     * <b>未实现</b>：无成员缺项。
     *
     * <p>MC 类型写 intermediary 名（{@code class_345} = {@code LerpingBossEvent}），构造函数可见性与上游
     * 一致（{@code public}）。
     */
    @Cancelable
    public static class BossEventProgress extends CustomizeGuiOverlayEvent {

        private final class_345 bossEvent;

        private final int x;

        private final int y;

        private int increment;

        public BossEventProgress(class_1041 window, class_332 guiGraphics, float partialTick,
                class_345 bossEvent, int x, int y, int increment) {
            super(window, guiGraphics, partialTick);
            this.bossEvent = Objects.requireNonNull(bossEvent, "Boss 血条事件");
            this.x = x;
            this.y = y;
            this.increment = increment;
        }

        public class_345 getBossEvent() {
            return bossEvent;
        }

        public int getX() {
            return x;
        }

        public int getY() {
            return y;
        }

        public int getIncrement() {
            return increment;
        }

        public void setIncrement(int increment) {
            this.increment = increment;
        }
    }
}
