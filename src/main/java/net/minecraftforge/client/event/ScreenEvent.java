package net.minecraftforge.client.event;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.class_332;
import net.minecraft.class_364;
import net.minecraft.class_437;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.Event.HasResult;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.ScreenEvent}
 *
 * <p>界面生命周期、绘制与输入（模组在这里往界面加控件、自绘、拦点击/按键）。原版类型名按运行期
 * intermediary 写法：{@code Screen}= {@code class_437}、{@code GuiGraphics}= {@code class_332}、
 * {@code GuiEventListener}= {@code class_364}。
 *
 * <p><b>可取消性逐档照抄上游，不在基类上统一标</b>。这一点不能图省事：上游只有
 * {@code Init.Pre}、{@code Render.Pre}、{@code RenderInventoryMobEffects}、{@code MouseButtonPressed.Pre}、
 * {@code MouseButtonReleased.Pre}、{@code MouseDragged.Pre}、{@code MouseScrolled.Pre}、
 * {@code KeyPressed.Pre/Post}、{@code KeyReleased.Pre/Post}、{@code CharacterTyped.Pre}、{@code Opening}
 * 这十几档带 {@code @Cancelable}；{@code Init.Post}、{@code Render.Post}、{@code Closing} 带不了。
 * 在基类上标一个，模组对 {@code Init.Post} 调 {@code setCanceled(true)} 就从「上游抛
 * UnsupportedOperationException」变成「静默生效」——这类分叉不崩、不错日志，只会让模组按错的前提走分支。
 *
 * <p><b>有结果的两档</b>：{@code MouseButtonPressed.Post} 与 {@code MouseButtonReleased.Post} 上游标
 * {@code @HasResult}（{@code Result} 决定这次点击算不算已处理），其余各档都没有结果。
 *
 * <p><b>已实现</b>（成员名、描述符、嵌套层级、构造器可见性逐条对齐上游 47.4.28）：
 * {@code ScreenEvent}（{@code getScreen()}）、{@code Init}/{@code Init.Pre}/{@code Init.Post}
 * （{@code getListenersList}/{@code addListener}/{@code removeListener}）、{@code Render}/Pre/Post、
 * {@code BackgroundRendered}、{@code RenderInventoryMobEffects}、{@code MouseInput}、
 * {@code MouseButtonPressed}/Pre/Post（含 {@code wasHandled()}）、{@code MouseButtonReleased}/Pre/Post、
 * {@code MouseDragged}/Pre/Post、{@code MouseScrolled}/Pre/Post、{@code KeyInput}、
 * {@code KeyPressed}/Pre/Post、{@code KeyReleased}/Pre/Post、{@code CharacterTyped}/Pre/Post、
 * {@code Opening}、{@code Closing}。
 *
 * <p><b>未实现</b>：这些事件的派发本身（本类只承载数据与可取消性；派发点在宿主的屏幕钩子里）。
 * 上游 47.4.28 的 {@code ScreenEvent} 没有在下面声明的成员了；{@code Init} 的 {@code add}/{@code remove}
 * 两个 {@link Consumer} 由派发方传入，我们照原样保存并在 {@code addListener}/{@code removeListener} 里调用，
 * 不做任何静默兜底。
 */
public abstract class ScreenEvent extends Event {

    private final class_437 screen;

    protected ScreenEvent(class_437 screen) {
        this.screen = Objects.requireNonNull(screen, "界面");
    }

    /** 事件发生时的界面。 */
    public class_437 getScreen() {
        return screen;
    }

    /**
     * 界面初始化。
     *
     * <p>上游把「往界面加控件」做成两个回调而不是直接改列表：列表是只读视图，增删必须走原版给出的
     * {@code add}/{@code remove}，否则加的控件不会进渲染与事件链。
     */
    public abstract static class Init extends ScreenEvent {

        private final Consumer<class_364> add;

        private final Consumer<class_364> remove;

        private final List<class_364> listenerList;

        protected Init(class_437 screen, List<class_364> listenerList, Consumer<class_364> add,
                Consumer<class_364> remove) {
            super(screen);
            this.listenerList = Collections.unmodifiableList(listenerList);
            this.add = add;
            this.remove = remove;
        }

        /** 界面当前监听的只读视图。 */
        public List<class_364> getListenersList() {
            return listenerList;
        }

        /** 往界面加一个监听器（走原版给出的回调，不是改上面的只读视图）。 */
        public void addListener(class_364 listener) {
            add.accept(listener);
        }

        /** 从界面移除一个监听器。 */
        public void removeListener(class_364 listener) {
            remove.accept(listener);
        }

        /** 原版初始化之前：取消掉就不初始化，控件与子列表也不会被清空。 */
        @Cancelable
        public static class Pre extends Init {
            public Pre(class_437 screen, List<class_364> list, Consumer<class_364> add,
                    Consumer<class_364> remove) {
                super(screen, list, add, remove);
            }
        }

        /** 原版初始化之后（不可取消）。 */
        public static class Post extends Init {
            public Post(class_437 screen, List<class_364> list, Consumer<class_364> add,
                    Consumer<class_364> remove) {
                super(screen, list, add, remove);
            }
        }
    }

    /** 界面绘制（每一帧）。 */
    public abstract static class Render extends ScreenEvent {

        private final class_332 guiGraphics;

        private final int mouseX;

        private final int mouseY;

        private final float partialTick;

        protected Render(class_437 screen, class_332 guiGraphics, int mouseX, int mouseY, float partialTick) {
            super(screen);
            this.guiGraphics = guiGraphics;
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

        /** 原版画之前：取消掉就整屏不画。 */
        @Cancelable
        public static class Pre extends Render {
            public Pre(class_437 screen, class_332 guiGraphics, int mouseX, int mouseY, float partialTick) {
                super(screen, guiGraphics, mouseX, mouseY, partialTick);
            }
        }

        /** 原版画之后（不可取消）。 */
        public static class Post extends Render {
            public Post(class_437 screen, class_332 guiGraphics, int mouseX, int mouseY, float partialTick) {
                super(screen, guiGraphics, mouseX, mouseY, partialTick);
            }
        }
    }

    /** 背景画完、tooltip 之前（不可取消）。 */
    public static class BackgroundRendered extends ScreenEvent {

        private final class_332 guiGraphics;

        public BackgroundRendered(class_437 screen, class_332 guiGraphics) {
            super(screen);
            this.guiGraphics = guiGraphics;
        }

        public class_332 getGuiGraphics() {
            return guiGraphics;
        }
    }

    /**
     * 在物品栏界面画药水效果之前（可取消：取消掉原版整段不画）。
     *
     * <p>上游允许在这里改显示密度与水平偏移，所以 {@code compact}/{@code horizontalOffset} 是可变字段。
     */
    @Cancelable
    public static class RenderInventoryMobEffects extends ScreenEvent {

        private final int availableSpace;

        private boolean compact;

        private int horizontalOffset;

        public RenderInventoryMobEffects(class_437 screen, int availableSpace, boolean compact,
                int horizontalOffset) {
            super(screen);
            this.availableSpace = availableSpace;
            this.compact = compact;
            this.horizontalOffset = horizontalOffset;
        }

        /** 物品栏右侧可用的宽度。 */
        public int getAvailableSpace() {
            return availableSpace;
        }

        /** 是否只画图标（紧凑模式）。 */
        public boolean isCompact() {
            return compact;
        }

        /** 效果栈距屏幕左边的水平偏移（正值更靠右）。 */
        public int getHorizontalOffset() {
            return horizontalOffset;
        }

        public void setHorizontalOffset(int offset) {
            horizontalOffset = offset;
        }

        public void addHorizontalOffset(int offset) {
            horizontalOffset += offset;
        }

        public void setCompact(boolean compact) {
            this.compact = compact;
        }
    }

    /**
     * 鼠标动作的公共父类（上游是 {@code private static abstract}，只有这一个文件里的子类能继承）。
     *
     * <p>坐标在这里是 {@code double}，与 {@link Render} 的 {@code int} 不同——照抄上游，不要「统一一下」。
     */
    private abstract static class MouseInput extends ScreenEvent {

        private final double mouseX;

        private final double mouseY;

        protected MouseInput(class_437 screen, double mouseX, double mouseY) {
            super(screen);
            this.mouseX = mouseX;
            this.mouseY = mouseY;
        }

        public double getMouseX() {
            return mouseX;
        }

        public double getMouseY() {
            return mouseY;
        }
    }

    /** 鼠标按下。 */
    public abstract static class MouseButtonPressed extends MouseInput {

        private final int button;

        public MouseButtonPressed(class_437 screen, double mouseX, double mouseY, int button) {
            super(screen, mouseX, mouseY);
            this.button = button;
        }

        public int getButton() {
            return button;
        }

        /** 原版处理之前：取消掉就吞掉这次点击，{@code Post} 也不会派发。 */
        @Cancelable
        public static class Pre extends MouseButtonPressed {
            public Pre(class_437 screen, double mouseX, double mouseY, int button) {
                super(screen, mouseX, mouseY, button);
            }
        }

        /**
         * 原版处理之后，<b>带结果</b>：{@code ALLOW} 强制算已处理、{@code DENY} 强制算未处理、
         * {@code DEFAULT} 用界面自己的返回值（见 {@link #wasHandled()}）。
         */
        @HasResult
        public static class Post extends MouseButtonPressed {

            private final boolean handled;

            public Post(class_437 screen, double mouseX, double mouseY, int button, boolean handled) {
                super(screen, mouseX, mouseY, button);
                this.handled = handled;
            }

            /** 界面自己是否已经把这次点击处理掉了。 */
            public boolean wasHandled() {
                return handled;
            }
        }
    }

    /** 鼠标松开。 */
    public abstract static class MouseButtonReleased extends MouseInput {

        private final int button;

        public MouseButtonReleased(class_437 screen, double mouseX, double mouseY, int button) {
            super(screen, mouseX, mouseY);
            this.button = button;
        }

        public int getButton() {
            return button;
        }

        /** 原版处理之前：取消掉就吞掉这次松开。 */
        @Cancelable
        public static class Pre extends MouseButtonReleased {
            public Pre(class_437 screen, double mouseX, double mouseY, int button) {
                super(screen, mouseX, mouseY, button);
            }
        }

        /** 原版处理之后，带结果（语义同 {@link MouseButtonPressed.Post}）。 */
        @HasResult
        public static class Post extends MouseButtonReleased {

            private final boolean handled;

            public Post(class_437 screen, double mouseX, double mouseY, int button, boolean handled) {
                super(screen, mouseX, mouseY, button);
                this.handled = handled;
            }

            public boolean wasHandled() {
                return handled;
            }
        }
    }

    /** 按住鼠标键拖动。 */
    public abstract static class MouseDragged extends MouseInput {

        private final int mouseButton;

        private final double dragX;

        private final double dragY;

        public MouseDragged(class_437 screen, double mouseX, double mouseY, int mouseButton, double dragX,
                double dragY) {
            super(screen, mouseX, mouseY);
            this.mouseButton = mouseButton;
            this.dragX = dragX;
            this.dragY = dragY;
        }

        public int getMouseButton() {
            return mouseButton;
        }

        public double getDragX() {
            return dragX;
        }

        public double getDragY() {
            return dragY;
        }

        /** 原版处理之前：取消掉就吞掉这次拖动。 */
        @Cancelable
        public static class Pre extends MouseDragged {
            public Pre(class_437 screen, double mouseX, double mouseY, int mouseButton, double dragX,
                    double dragY) {
                super(screen, mouseX, mouseY, mouseButton, dragX, dragY);
            }
        }

        /** 原版处理之后（不可取消）。 */
        public static class Post extends MouseDragged {
            public Post(class_437 screen, double mouseX, double mouseY, int mouseButton, double dragX,
                    double dragY) {
                super(screen, mouseX, mouseY, mouseButton, dragX, dragY);
            }
        }
    }

    /** 滚轮。 */
    public abstract static class MouseScrolled extends MouseInput {

        private final double scrollDelta;

        public MouseScrolled(class_437 screen, double mouseX, double mouseY, double scrollDelta) {
            super(screen, mouseX, mouseY);
            this.scrollDelta = scrollDelta;
        }

        public double getScrollDelta() {
            return scrollDelta;
        }

        /** 原版处理之前：取消掉就吞掉这次滚动。 */
        @Cancelable
        public static class Pre extends MouseScrolled {
            public Pre(class_437 screen, double mouseX, double mouseY, double scrollDelta) {
                super(screen, mouseX, mouseY, scrollDelta);
            }
        }

        /** 原版处理之后（不可取消）。 */
        public static class Post extends MouseScrolled {
            public Post(class_437 screen, double mouseX, double mouseY, double scrollDelta) {
                super(screen, mouseX, mouseY, scrollDelta);
            }
        }
    }

    /** 键盘的公共父类（上游同样是 {@code private static abstract}）。 */
    private abstract static class KeyInput extends ScreenEvent {

        private final int keyCode;

        private final int scanCode;

        private final int modifiers;

        protected KeyInput(class_437 screen, int keyCode, int scanCode, int modifiers) {
            super(screen);
            this.keyCode = keyCode;
            this.scanCode = scanCode;
            this.modifiers = modifiers;
        }

        /** GLFW（平台无关）键码。 */
        public int getKeyCode() {
            return keyCode;
        }

        /** 平台相关的扫描码。 */
        public int getScanCode() {
            return scanCode;
        }

        /** 修饰键位域。 */
        public int getModifiers() {
            return modifiers;
        }
    }

    /** 按下键盘键。 */
    public abstract static class KeyPressed extends KeyInput {

        public KeyPressed(class_437 screen, int keyCode, int scanCode, int modifiers) {
            super(screen, keyCode, scanCode, modifiers);
        }

        /** 原版处理之前：取消掉就绕过界面的按键处理，{@code Post} 也不派发。 */
        @Cancelable
        public static class Pre extends KeyPressed {
            public Pre(class_437 screen, int keyCode, int scanCode, int modifiers) {
                super(screen, keyCode, scanCode, modifiers);
            }
        }

        /** 原版处理之后：取消掉就把这次按键算作已处理。 */
        @Cancelable
        public static class Post extends KeyPressed {
            public Post(class_437 screen, int keyCode, int scanCode, int modifiers) {
                super(screen, keyCode, scanCode, modifiers);
            }
        }
    }

    /** 松开键盘键。 */
    public abstract static class KeyReleased extends KeyInput {

        public KeyReleased(class_437 screen, int keyCode, int scanCode, int modifiers) {
            super(screen, keyCode, scanCode, modifiers);
        }

        /** 原版处理之前：取消掉就绕过界面的松键处理，{@code Post} 也不派发。 */
        @Cancelable
        public static class Pre extends KeyReleased {
            public Pre(class_437 screen, int keyCode, int scanCode, int modifiers) {
                super(screen, keyCode, scanCode, modifiers);
            }
        }

        /** 原版处理之后：取消掉就把这次松键算作已处理。 */
        @Cancelable
        public static class Post extends KeyReleased {
            public Post(class_437 screen, int keyCode, int scanCode, int modifiers) {
                super(screen, keyCode, scanCode, modifiers);
            }
        }
    }

    /** 输入字符（码点）。 */
    public static class CharacterTyped extends ScreenEvent {

        private final char codePoint;

        private final int modifiers;

        public CharacterTyped(class_437 screen, char codePoint, int modifiers) {
            super(screen);
            this.codePoint = codePoint;
            this.modifiers = modifiers;
        }

        public char getCodePoint() {
            return codePoint;
        }

        public int getModifiers() {
            return modifiers;
        }

        /** 原版处理之前：取消掉就绕过界面的字符处理，{@code Post} 也不派发。 */
        @Cancelable
        public static class Pre extends CharacterTyped {
            public Pre(class_437 screen, char codePoint, int modifiers) {
                super(screen, codePoint, modifiers);
            }
        }

        /** 原版处理之后（不可取消）。 */
        public static class Post extends CharacterTyped {
            public Post(class_437 screen, char codePoint, int modifiers) {
                super(screen, codePoint, modifiers);
            }
        }
    }

    /**
     * 打开某个界面之前（可取消：取消掉就不打开，原界面留着）。
     *
     * <p>{@code currentScreen} 可以为 {@code null}（当时没有界面），所以这里不做非空校验；
     * {@code newScreen} 可以被改成另一个界面，也可以改成 {@code null}。
     */
    @Cancelable
    public static class Opening extends ScreenEvent {

        private final class_437 currentScreen;

        private class_437 newScreen;

        public Opening(class_437 currentScreen, class_437 screen) {
            super(screen);
            this.currentScreen = currentScreen;
            this.newScreen = screen;
        }

        /** 事件发生那一刻已经打开的界面；当时没有界面时为 {@code null}。 */
        public class_437 getCurrentScreen() {
            return currentScreen;
        }

        /** 不取消的话将要打开的界面。 */
        public class_437 getNewScreen() {
            return newScreen;
        }

        public void setNewScreen(class_437 newScreen) {
            this.newScreen = newScreen;
        }
    }

    /** 关闭某个界面之前（不可取消）。 */
    public static class Closing extends ScreenEvent {

        public Closing(class_437 screen) {
            super(screen);
        }
    }
}
