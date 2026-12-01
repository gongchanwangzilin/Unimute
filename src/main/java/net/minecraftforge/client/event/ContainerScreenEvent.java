package net.minecraftforge.client.event;

import net.minecraft.class_332;
import net.minecraft.class_465;
import net.minecraftforge.eventbus.api.Event;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.ContainerScreenEvent}
 *
 * <p>容器界面（箱子、熔炉这类）的绘制钩子。{@code AbstractContainerScreen} = {@code class_465}，
 * {@code GuiGraphics} = {@code class_332}。
 *
 * <p><b>两档都不可取消、都没有结果</b>——它们只给模组一个「已经画到这儿了，你可以再叠点东西」的位置，
 * 不参与「画不画」的决策。往这两档上加 {@code @Cancelable} 会让模组的 {@code setCanceled(false)}
 * 从「上游抛异常」变成静默成功。
 *
 * <p><b>已实现</b>（成员名、描述符、嵌套层级、构造器可见性逐条对齐上游 47.4.28）：
 * {@code ContainerScreenEvent}（{@code getContainerScreen()}）、{@code Render}（{@code getGuiGraphics()}/
 * {@code getMouseX()}/{@code getMouseY()}）、{@code Render.Foreground}、{@code Render.Background}。
 *
 * <p><b>未实现</b>：派发本身（派发点在宿主的容器界面钩子里）。上游 47.4.28 没有别的嵌套类与成员。
 */
public abstract class ContainerScreenEvent extends Event {

    private final class_465<?> containerScreen;

    protected ContainerScreenEvent(class_465<?> containerScreen) {
        this.containerScreen = containerScreen;
    }

    /** 事件对应的容器界面。 */
    public class_465<?> getContainerScreen() {
        return containerScreen;
    }

    /** 容器界面每次绘制都会走这里。 */
    public abstract static class Render extends ContainerScreenEvent {

        private final class_332 guiGraphics;

        private final int mouseX;

        private final int mouseY;

        protected Render(class_465<?> guiContainer, class_332 guiGraphics, int mouseX, int mouseY) {
            super(guiContainer);
            this.guiGraphics = guiGraphics;
            this.mouseX = mouseX;
            this.mouseY = mouseY;
        }

        public class_332 getGuiGraphics() {
            return guiGraphics;
        }

        public int getMouseX() {
            return mouseX;
        }

        public int getMouseY() {
            return mouseY;
        }

        /**
         * 前景层与元素画完、tooltip 与拖着的物品堆之前。
         *
         * <p>位置在「其它界面元素之上、tooltip 之下」，用来画格子或物品堆特有的覆盖层。
         */
        public static class Foreground extends Render {
            public Foreground(class_465<?> guiContainer, class_332 guiGraphics, int mouseX, int mouseY) {
                super(guiContainer, guiGraphics, mouseX, mouseY);
            }
        }

        /** 背景层与元素画完之后，用来加新的背景元素。 */
        public static class Background extends Render {
            public Background(class_465<?> guiContainer, class_332 guiGraphics, int mouseX, int mouseY) {
                super(guiContainer, guiGraphics, mouseX, mouseY);
            }
        }
    }
}
