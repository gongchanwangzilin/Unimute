package net.minecraftforge.client.event;

import net.minecraftforge.eventbus.api.Event;

/**
 * 输入事件（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.client.event.InputEvent}）。
 *
 * <p>语料里用到三族：
 * <ul>
 *   <li>{@code InputEvent.Key}（{@code getKey()} 15 次、{@code getAction()} 17 次、{@code getScanCode()} 11 次）——
 *       模组拿它做「按了什么键」；</li>
 *   <li>{@code InputEvent.MouseButton.Pre/Post}（{@code setCanceled(true)} 7 次）——拦鼠标点击；</li>
 *   <li>{@code InputEvent.InteractionKeyMappingTriggered}（{@code setCanceled} 16 次、{@code setSwingHand} 6 次）——
 *       拦「使用/攻击」这类绑定；</li>
 *   <li>{@code InputEvent.MouseScrollingEvent}（{@code getScrollDelta()} 7 次）。</li>
 * </ul>
 *
 * <p>上游这些类里只有能拦的那几档是可取消的（{@code Key} 不可取消，{@code MouseButton.Pre}、
 * {@code InteractionKeyMappingTriggered}、{@code MouseScrollingEvent} 可取消）。<b>照抄，不要一律标上</b>——
 * 给不可取消的事件标上，会让模组的 {@code setCanceled} 从「上游会抛」变成「静默生效」，两边行为分叉。
 *
 * <p><b>未实现</b>：派发，以及语料没用到的 {@code MouseButton.Post}、{@code MouseScrolled}、{@code Key#isRepeat} 一类。
 */
public abstract class InputEvent extends Event {

    protected InputEvent() {}

    /** 键盘按键（不可取消：上游它不实现 {@code ICancellableEvent}）。 */
    public static class Key extends InputEvent {

        private final int key;

        private final int scanCode;

        private final int action;

        private final int modifiers;

        public Key(int key, int scanCode, int action, int modifiers) {
            this.key = key;
            this.scanCode = scanCode;
            this.action = action;
            this.modifiers = modifiers;
        }

        /** GLFW 键码。 */
        public int getKey() {
            return key;
        }

        /** 平台扫描码。 */
        public int getScanCode() {
            return scanCode;
        }

        /** GLFW 动作：{@code 0} 松开、{@code 1} 按下、{@code 2} 重复。 */
        public int getAction() {
            return action;
        }

        public int getModifiers() {
            return modifiers;
        }
    }

    /** 鼠标按键。 */
    public static class MouseButton extends InputEvent {

        private final int button;

        private final int action;

        private final int modifiers;

        public MouseButton(int button, int action, int modifiers) {
            this.button = button;
            this.action = action;
            this.modifiers = modifiers;
        }

        public int getButton() {
            return button;
        }

        public int getAction() {
            return action;
        }

        public int getModifiers() {
            return modifiers;
        }

        /** 原版处理之前：可取消（上游 {@code Pre} 实现 {@code ICancellableEvent}）。 */
        @net.minecraftforge.eventbus.api.Cancelable
        public static class Pre extends MouseButton {
            public Pre(int button, int action, int modifiers) {
                super(button, action, modifiers);
            }
        }

        /** 原版处理之后（不可取消）。 */
        public static class Post extends MouseButton {
            public Post(int button, int action, int modifiers) {
                super(button, action, modifiers);
            }
        }
    }

    /**
     * 「使用/攻击」这类绑定被触发（可取消）。
     *
     * <p>{@code setSwingHand(true)} 决定原版是否还要播一次挥手；模组拿它做「不挥手的使用」。
     */
    @net.minecraftforge.eventbus.api.Cancelable
    public static class InteractionKeyMappingTriggered extends InputEvent {

        private final int button;

        private final net.minecraft.class_304 keyMapping;

        private final net.minecraft.class_1268 hand;

        private boolean swingHand = true;

        public InteractionKeyMappingTriggered(int button, net.minecraft.class_304 keyMapping,
                net.minecraft.class_1268 hand) {
            this.button = button;
            this.keyMapping = keyMapping;
            this.hand = hand;
        }

        /** 哪个鼠标键触发（{@code -1} 表示键盘/其它）。 */
        public int getButton() {
            return button;
        }

        /** 触发的绑定。 */
        public net.minecraft.class_304 getKeyMapping() {
            return keyMapping;
        }

        /** 用哪只手。 */
        public net.minecraft.class_1268 getHand() {
            return hand;
        }

        /** 是否还要播挥手动画。 */
        public boolean shouldSwingHand() {
            return swingHand;
        }

        public void setSwingHand(boolean value) {
            this.swingHand = value;
        }
    }

    /** 滚轮（可取消）。 */
    @net.minecraftforge.eventbus.api.Cancelable
    public static class MouseScrollingEvent extends InputEvent {

        private final double scrollDelta;

        private final double mouseX;

        private final double mouseY;

        private final int mouseButton;

        public MouseScrollingEvent(double scrollDelta, double mouseX, double mouseY, int mouseButton) {
            this.scrollDelta = scrollDelta;
            this.mouseX = mouseX;
            this.mouseY = mouseY;
            this.mouseButton = mouseButton;
        }

        /** 滚动量（正数向上）。 */
        public double getScrollDelta() {
            return scrollDelta;
        }

        public double getMouseX() {
            return mouseX;
        }

        public double getMouseY() {
            return mouseY;
        }

        public int getMouseButton() {
            return mouseButton;
        }
    }
}
