package net.minecraftforge.client.event;

import java.util.Objects;
import net.minecraft.class_1799;
import net.minecraft.class_332;
import net.minecraftforge.eventbus.api.Event;

/**
 * 画提示框（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.event.RenderTooltipEvent}）。
 *
 * <p>语料里 {@code Pre} 的 {@code getX()}/{@code getY()} 各 7 次：模组读坐标去对齐自己的内容。
 * {@code setX}/{@code setY} 也实现了——上游它们是真的改位置，只读不改会让「挪提示框」的模组静默无效。
 *
 * <p>上游的 {@code Pre} 还带字体、组件列表、定位器那些成员；它们的类型（{@code Font}、
 * {@code ClientTooltipComponent}、{@code ClientTooltipPositioner}）我们还没逐个核对 intermediary 名，
 * 所以这里不声明——声明成猜的名字会在运行期 {@code NoSuchMethodError} 指着我们。
 */
public abstract class RenderTooltipEvent extends Event {

    private final class_1799 itemStack;

    private final class_332 guiGraphics;

    private int x;

    private int y;

    protected RenderTooltipEvent(class_1799 itemStack, class_332 guiGraphics, int x, int y) {
        this.itemStack = itemStack;
        this.guiGraphics = Objects.requireNonNull(guiGraphics, "绘制上下文");
        this.x = x;
        this.y = y;
    }

    /** 触发提示框的物品（可能是空栈，例如在 GUI 里悬停非物品元素时）。 */
    public class_1799 getItemStack() {
        return itemStack;
    }

    public class_332 getGuiGraphics() {
        return guiGraphics;
    }

    public int getX() {
        return x;
    }

    public int getY() {
        return y;
    }

    public void setX(int value) {
        this.x = value;
    }

    public void setY(int value) {
        this.y = value;
    }

    /** 原版画之前（模组可以改坐标、换字体）。 */
    public static class Pre extends RenderTooltipEvent {
        public Pre(class_1799 itemStack, class_332 guiGraphics, int x, int y) {
            super(itemStack, guiGraphics, x, y);
        }
    }

    /** 原版画之后。 */
    public static class Post extends RenderTooltipEvent {
        public Post(class_1799 itemStack, class_332 guiGraphics, int x, int y) {
            super(itemStack, guiGraphics, x, y);
        }
    }
}
