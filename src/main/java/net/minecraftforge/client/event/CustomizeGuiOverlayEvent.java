package net.minecraftforge.client.event;

import java.util.ArrayList;
import java.util.Objects;
import net.minecraft.class_1041;
import net.minecraft.class_332;
import net.minecraftforge.eventbus.api.Event;

/**
 * 调试屏文本定制（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.event.CustomizeGuiOverlayEvent} 与其 {@code DebugText} 子类）。
 *
 * <p>上游形状（{@code javap} 原文）：基类抽象，构造函数 {@code (Window, GuiGraphics, float)} 与三个访问器；
 * 子类 {@code DebugText} 多两个 {@code ArrayList<String>}（左/右两栏），访问器 {@code getLeft()}/{@code getRight()}
 * 返回**那个 ArrayList 本身**（模组往里 add 行），所以这里不返回拷贝——返回拷贝会让模组加的行消失，
 * 而它自己看不到任何失败。
 *
 * <p>{@code Window} / {@code GuiGraphics} 用 intermediary 名（{@code class_1041} / {@code class_332}），
 * 那是模组字节码描述符里的名字。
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
}
