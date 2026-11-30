package net.minecraftforge.client.event;

import java.util.Objects;
import net.minecraft.class_332;
import net.minecraft.class_437;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;

/**
 * 界面生命周期与渲染（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.event.ScreenEvent}）。
 *
 * <p>语料里用的是这三族：
 * <ul>
 *   <li>{@code ScreenEvent.Init.Pre/Post}（{@code getScreen()} 共 33 次）——模组在这里往界面加按钮；</li>
 *   <li>{@code ScreenEvent.Render.Pre/Post}（{@code getScreen()}/{@code getGuiGraphics()}/{@code getMouseX()}/{@code getMouseY()}）——自绘；</li>
 *   <li>{@code ScreenEvent.MouseButtonPressed.Pre}（{@code getScreen()}/{@code getMouseX()}/{@code getMouseY()}，坐标是 {@code double}）——拦点击。</li>
 * </ul>
 *
 * <p><b>可取消性</b>：上游这一族都实现 {@code ICancellableEvent}，{@code Pre} 那些档模组会
 * {@code setCanceled(true)} 来吞掉原版动作。所以我们把 {@link Cancelable} 标在基类上——
 * {@code Event#isCancelable()} 沿父类链找注解，子类因此都可取消，与上游一致。
 *
 * <p><b>未实现</b>：这些事件的派发，以及语料没用到的成员（{@code ScreenEvent.Opening}、
 * {@code MouseButtonReleased}、{@code MouseScrolled}、{@code KeyPressed} 等）。缺的成员不声明成空壳：
 * 声明了就总会有人调到它。
 */
@Cancelable
public abstract class ScreenEvent extends Event {

    private final class_437 screen;

    protected ScreenEvent(class_437 screen) {
        this.screen = Objects.requireNonNull(screen, "界面");
    }

    /** 事件发生时的界面。 */
    public class_437 getScreen() {
        return screen;
    }

    /** 界面初始化（模组在这里往界面里加控件）。 */
    public static class Init extends ScreenEvent {

        public Init(class_437 screen) {
            super(screen);
        }

        /** 原版初始化之前：加进去的控件原版也会看到。 */
        public static class Pre extends Init {
            public Pre(class_437 screen) {
                super(screen);
            }
        }

        /** 原版初始化之后。 */
        public static class Post extends Init {
            public Post(class_437 screen) {
                super(screen);
            }
        }
    }

    /** 界面渲染（每一帧）。 */
    public static class Render extends ScreenEvent {

        private final class_332 guiGraphics;

        private final int mouseX;

        private final int mouseY;

        private final float partialTick;

        public Render(class_437 screen, class_332 guiGraphics, int mouseX, int mouseY, float partialTick) {
            super(screen);
            this.guiGraphics = Objects.requireNonNull(guiGraphics, "绘制上下文");
            this.mouseX = mouseX;
            this.mouseY = mouseY;
            this.partialTick = partialTick;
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

        public float getPartialTick() {
            return partialTick;
        }

        /** 原版画之前。 */
        public static class Pre extends Render {
            public Pre(class_437 screen, class_332 guiGraphics, int mouseX, int mouseY, float partialTick) {
                super(screen, guiGraphics, mouseX, mouseY, partialTick);
            }
        }

        /** 原版画之后。 */
        public static class Post extends Render {
            public Post(class_437 screen, class_332 guiGraphics, int mouseX, int mouseY, float partialTick) {
                super(screen, guiGraphics, mouseX, mouseY, partialTick);
            }
        }
    }

    /** 鼠标按下。上游坐标是 {@code double}（与 {@link Render} 的 {@code int} 不同，照抄）。 */
    public static class MouseButtonPressed extends ScreenEvent {

        private final double mouseX;

        private final double mouseY;

        private final int button;

        public MouseButtonPressed(class_437 screen, double mouseX, double mouseY, int button) {
            super(screen);
            this.mouseX = mouseX;
            this.mouseY = mouseY;
            this.button = button;
        }

        public double getMouseX() {
            return mouseX;
        }

        public double getMouseY() {
            return mouseY;
        }

        public int getButton() {
            return button;
        }

        /** 原版处理之前：取消掉就吞掉这次点击。 */
        public static class Pre extends MouseButtonPressed {
            public Pre(class_437 screen, double mouseX, double mouseY, int button) {
                super(screen, mouseX, mouseY, button);
            }
        }

        /** 原版处理之后。 */
        public static class Post extends MouseButtonPressed {
            public Post(class_437 screen, double mouseX, double mouseY, int button) {
                super(screen, mouseX, mouseY, button);
            }
        }
    }
}
