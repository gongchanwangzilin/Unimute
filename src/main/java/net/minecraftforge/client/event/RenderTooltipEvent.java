package net.minecraftforge.client.event;

import java.util.Objects;
import net.minecraft.class_1799;
import net.minecraft.class_327;
import net.minecraft.class_332;
import net.minecraft.class_5684;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.RenderTooltipEvent}
 *
 * <p>画提示框（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.event.RenderTooltipEvent}）。
 *
 * <p>语料里 {@code Pre} 的 {@code getX()}/{@code getY()} 各 7 次：模组读坐标去对齐自己的内容。
 * {@code setX}/{@code setY} 也实现了——上游它们是真的改位置，只读不改会让「挪提示框」的模组静默无效。
 *
 * <p>上游的 {@code Pre} 还带字体、组件列表、定位器那些成员；它们的类型（{@code Font}、
 * {@code ClientTooltipComponent}、{@code ClientTooltipPositioner}）我们还没逐个核对 intermediary 名，
 * 所以这里不声明——声明成猜的名字会在运行期 {@code NoSuchMethodError} 指着我们。
 *
 * <p><b>本轮补齐的嵌套类</b>：{@link Color}（上游 {@code RenderTooltipEvent.Color}）——成员名、描述符、
 * 构造器可见性与上游逐个核对；它承载的是提示框的背景/边框渐变色。上游还有 {@code GatherComponents}
 * 与 {@code Pre}/{@code Post} 上更宽的成员面，本轮不在交付清单内，**未实现**（模组用到时得到
 * {@code NoSuchMethodError}/{@code NoClassDefFoundError}，不是被静默忽略）。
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

    /**
     * 原版画之前（模组可以改坐标、换字体）。
     *
     * <p><b>可取消</b>：上游 {@code RenderTooltipEvent$Pre} 的类级 {@code RuntimeVisibleAnnotations} 有
     * {@code Lnet/minecraftforge/eventbus/api/Cancelable;}（{@code javap -v} 原文）；{@code $Color} 在
     * 47.4.28 里存在但没有这个注解，{@code $Post} 上游 47.4.28 <b>根本没有</b>——所以「整段替换提示框」
     * 只在 {@code Pre} 上能取消。
     * 缺这一格时模组在提示框渲染里 {@code setCanceled(true)} 会被 {@code Event#setCanceled} 抛出去。
     */
    @Cancelable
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

    /**
     * 提示框配色（背景渐变 + 边框渐变）。模组在这一档里改颜色，而不是整段替换提示框。
     *
     * <p>上游成员：构造器 {@code (ItemStack, GuiGraphics, int, int, Font, int, int, int,
     * List<ClientTooltipComponent>)}、{@code getBackgroundStart()}/{@code getBackgroundEnd()}、
     * {@code setBackground(int)}、{@code setBackgroundStart(int)}/{@code setBackgroundEnd(int)}、
     * {@code getBorderStart()}/{@code getBorderEnd()}、{@code setBorderStart(int)}/{@code setBorderEnd(int)}、
     * {@code getOriginalBackgroundStart()}/{@code getOriginalBackgroundEnd()}、
     * {@code getOriginalBorderStart()}/{@code getOriginalBorderEnd()}。
     *
     * <p><b>已实现</b>：上面十四个方法全部按上游语义实现——{@code setBackground} 同时写渐变的两端
     * （上游就是这么写的，只写一端会让背景变成两色渐变），{@code getOriginal*} 返回**修改前**的初始值
     * （模组靠它算自己的混合色，返回当前值等于把它锁死在自己的改动上）。
     *
     * <p><b>构造器描述符照抄上游，但字体与组件列表不被承载</b>：本类的基类
     * （既有的 {@link RenderTooltipEvent}）构造器只有 {@code (ItemStack, GuiGraphics, int, int)}，
     * 本轮不改既有成员，所以 {@code font}/{@code components} 两个参数收下后不存。
     * 这一档的全部用途是改颜色，{@code Color} 也只有颜色状态；上游基类的 {@code getFont()}/
     * {@code getComponents()} 在这里是**缺位**（调用得到 {@code NoSuchMethodError}），不是返回假值。
     *
     * <p>MC 类型写 intermediary 名（{@code class_327} = {@code Font}、{@code class_5684} =
     * {@code ClientTooltipComponent}）。
     */
    public static class Color extends RenderTooltipEvent {

        private final int originalBackground;

        private final int originalBorderStart;

        private final int originalBorderEnd;

        private int backgroundStart;

        private int backgroundEnd;

        private int borderStart;

        private int borderEnd;

        public Color(class_1799 stack, class_332 graphics, int x, int y, class_327 fr, int background,
                int borderStart, int borderEnd, java.util.List<class_5684> components) {
            super(stack, graphics, x, y);
            this.originalBackground = background;
            this.originalBorderStart = borderStart;
            this.originalBorderEnd = borderEnd;
            this.backgroundStart = background;
            this.backgroundEnd = background;
            this.borderStart = borderStart;
            this.borderEnd = borderEnd;
        }

        public int getBackgroundStart() {
            return backgroundStart;
        }

        public int getBackgroundEnd() {
            return backgroundEnd;
        }

        public void setBackground(int background) {
            this.backgroundStart = background;
            this.backgroundEnd = background;
        }

        public void setBackgroundStart(int backgroundStart) {
            this.backgroundStart = backgroundStart;
        }

        public void setBackgroundEnd(int backgroundEnd) {
            this.backgroundEnd = backgroundEnd;
        }

        public int getBorderStart() {
            return borderStart;
        }

        public void setBorderStart(int borderStart) {
            this.borderStart = borderStart;
        }

        public int getBorderEnd() {
            return borderEnd;
        }

        public void setBorderEnd(int borderEnd) {
            this.borderEnd = borderEnd;
        }

        public int getOriginalBackgroundStart() {
            return originalBackground;
        }

        public int getOriginalBackgroundEnd() {
            return originalBackground;
        }

        public int getOriginalBorderStart() {
            return originalBorderStart;
        }

        public int getOriginalBorderEnd() {
            return originalBorderEnd;
        }
    }
}
