package net.minecraftforge.client.event;

import net.minecraft.class_1041;
import net.minecraft.class_332;
import net.minecraftforge.client.gui.overlay.NamedGuiOverlay;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;

/**
 * 画某一段 HUD（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.event.RenderGuiOverlayEvent}）。
 *
 * <p>语料里 {@code getGuiGraphics()} 各 7 次（Pre / Post）。它与 {@link RenderGuiEvent} 是
 * <b>两个独立的类</b>（模组按类名 {@code addListener}），所以不能合并。
 *
 * <p><b>可取消性照抄上游</b>：{@code Pre} 可取消（取消就这一段不画），{@code Post} 不可取消。
 */
public class RenderGuiOverlayEvent extends Event {

    private final class_1041 window;

    private final class_332 guiGraphics;

    private final float partialTick;

    private final NamedGuiOverlay overlay;

    public RenderGuiOverlayEvent(class_1041 window, class_332 guiGraphics, float partialTick,
            NamedGuiOverlay overlay) {
        // 上游四行都是**纯赋值**，一格校验都没有（sources jar 里 @ApiStatus.Internal protected
        // RenderGuiOverlayEvent(Window, GuiGraphics, float, NamedGuiOverlay) 的方法体只有四个 putfield）。
        // 这里曾经加过 requireNonNull(window/guiGraphics/overlay)，代价不是「更严」：
        // ForgeGui#dispatchOverlays 的契约就写着「窗口与绘制上下文是 GL 侧的东西，测试里给 null」，
        // 于是那条判据自己把「不建窗口也能测派发」这条路堵死——实测形态是
        // NullPointerException at RenderGuiOverlayEvent.<init>，出在我们自己的派发器里。
        this.window = window;
        this.guiGraphics = guiGraphics;
        this.partialTick = partialTick;
        this.overlay = overlay;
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

    /** 正在画的那一段（模组按它判断「是不是原版的血条」）。 */
    public NamedGuiOverlay getOverlay() {
        return overlay;
    }

    /** 画这一段之前。 */
    @Cancelable
    public static class Pre extends RenderGuiOverlayEvent {
        public Pre(class_1041 window, class_332 guiGraphics, float partialTick, NamedGuiOverlay overlay) {
            super(window, guiGraphics, partialTick, overlay);
        }
    }

    /** 画这一段之后。 */
    public static class Post extends RenderGuiOverlayEvent {
        public Post(class_1041 window, class_332 guiGraphics, float partialTick, NamedGuiOverlay overlay) {
            super(window, guiGraphics, partialTick, overlay);
        }
    }
}
