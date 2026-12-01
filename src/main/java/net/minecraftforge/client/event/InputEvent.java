package net.minecraftforge.client.event;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.InputEvent}
 *
 * <p>输入事件。原版类型名按运行期 intermediary 写法：{@code KeyMapping} = {@code class_304}、
 * {@code InteractionHand} = {@code class_1268}。
 *
 * <p><b>可取消性逐档照抄上游</b>：{@code Key} 不可取消（上游不实现 {@code ICancellableEvent}），
 * {@code MouseButton.Pre}、{@code MouseScrollingEvent}、{@code InteractionKeyMappingTriggered} 可取消，
 * {@code MouseButton.Post} 不可取消。给不可取消的那档标上，模组的 {@code setCanceled(false)} 就从
 * 「上游抛 {@code UnsupportedOperationException}」变成静默成功，两边行为分叉。
 *
 * <p><b>已实现</b>（成员名、描述符、嵌套层级、构造器可见性逐条对齐上游 47.4.28）：
 * {@code InputEvent}、{@code MouseButton}/{@code MouseButton.Pre}/{@code MouseButton.Post}、
 * {@code MouseScrollingEvent}（含 {@code isLeftDown()}/{@code isMiddleDown()}/{@code isRightDown()}）、
 * {@code Key}、{@code InteractionKeyMappingTriggered}（含 {@code isAttack()}/{@code isUseItem()}/
 * {@code isPickBlock()}/{@code setSwingHand()}/{@code shouldSwingHand()}/{@code getHand()}/{@code getKeyMapping()}）。
 *
 * <p><b>与上游的差别（只多不少）</b>：{@code InteractionKeyMappingTriggered#getButton()} 是本仓库早期垫片
 * 就有的成员，上游 47.4.28 没有它。它返回构造时那个原始鼠标键码，与 {@code isAttack/isUseItem/isPickBlock}
 * 同源，不是假值；保留它是为了不打断已按它写的调用方，模组按上游编译不会引用到它。
 *
 * <p><b>未实现</b>：派发本身（派发点在宿主的输入钩子里）。上游 47.4.28 没有别的嵌套类与成员。
 */
public abstract class InputEvent extends Event {

    protected InputEvent() {}

    /**
     * 鼠标键按下/松开。
     *
     * <p>上游是 {@code abstract}，构造器 {@code protected}：模组只监听，从不构造。
     */
    public abstract static class MouseButton extends InputEvent {

        private final int button;

        private final int action;

        private final int modifiers;

        protected MouseButton(int button, int action, int modifiers) {
            this.button = button;
            this.action = action;
            this.modifiers = modifiers;
        }

        /** GLFW 鼠标键码。 */
        public int getButton() {
            return button;
        }

        /** GLFW 动作：{@code 0} 松开、{@code 1} 按下。 */
        public int getAction() {
            return action;
        }

        /** 修饰键位域。 */
        public int getModifiers() {
            return modifiers;
        }

        /** 原版处理之前：取消掉原版（绑定与界面）就不处理这次鼠标事件。 */
        @Cancelable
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
     * 没有界面、且玩家已加载时滚轮（可取消）。
     *
     * <p>构造器的三个布尔是「滚的那一刻三个键各自按没按下」，与坐标一样是事件发生时的快照。
     */
    @Cancelable
    public static class MouseScrollingEvent extends InputEvent {

        private final double scrollDelta;

        private final double mouseX;

        private final double mouseY;

        private final boolean leftDown;

        private final boolean middleDown;

        private final boolean rightDown;

        public MouseScrollingEvent(double scrollDelta, boolean leftDown, boolean middleDown, boolean rightDown,
                double mouseX, double mouseY) {
            this.scrollDelta = scrollDelta;
            this.leftDown = leftDown;
            this.middleDown = middleDown;
            this.rightDown = rightDown;
            this.mouseX = mouseX;
            this.mouseY = mouseY;
        }

        /** 滚动量（正数向上）。 */
        public double getScrollDelta() {
            return scrollDelta;
        }

        /** 左键当时是否按下。 */
        public boolean isLeftDown() {
            return leftDown;
        }

        /** 右键当时是否按下。 */
        public boolean isRightDown() {
            return rightDown;
        }

        /** 中键当时是否按下。 */
        public boolean isMiddleDown() {
            return middleDown;
        }

        public double getMouseX() {
            return mouseX;
        }

        public double getMouseY() {
            return mouseY;
        }
    }

    /** 键盘按键（不可取消）。 */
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

    /**
     * 「使用物品 / 选取方块 / 攻击」这类默认绑在鼠标键上的绑定被触发（可取消）。
     *
     * <p>取消后绑定动作不再继续，但挥手仍按 {@link #shouldSwingHand()} 决定——上游原话是
     * 「无论取消与否都生效」，所以这个开关独立于取消状态。
     */
    @Cancelable
    public static class InteractionKeyMappingTriggered extends InputEvent {

        private final int button;

        private final net.minecraft.class_304 keyMapping;

        private final net.minecraft.class_1268 hand;

        private boolean handSwing = true;

        public InteractionKeyMappingTriggered(int button, net.minecraft.class_304 keyMapping,
                net.minecraft.class_1268 hand) {
            this.button = button;
            this.keyMapping = keyMapping;
            this.hand = hand;
        }

        /**
         * 触发这次输入的鼠标键码。
         *
         * <p><b>上游 47.4.28 没有这个成员</b>，见类注释；它返回的是构造时的原始值，不是推出来的。
         */
        public int getButton() {
            return button;
        }

        public void setSwingHand(boolean value) {
            handSwing = value;
        }

        /** 是否还要挥手（与取消状态无关）。 */
        public boolean shouldSwingHand() {
            return handSwing;
        }

        /** 用哪只手；使用物品时两只手各派发一次，攻击与选取方块恒为主手。 */
        public net.minecraft.class_1268 getHand() {
            return hand;
        }

        /** 是否是左键（攻击）。 */
        public boolean isAttack() {
            return button == 0;
        }

        /** 是否是右键（使用物品）。 */
        public boolean isUseItem() {
            return button == 1;
        }

        /** 是否是中键（选取方块）。 */
        public boolean isPickBlock() {
            return button == 2;
        }

        /** 触发这次输入的绑定。 */
        public net.minecraft.class_304 getKeyMapping() {
            return keyMapping;
        }
    }
}
