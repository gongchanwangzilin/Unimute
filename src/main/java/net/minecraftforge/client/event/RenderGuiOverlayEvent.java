package net.minecraftforge.client.event;

import java.util.Objects;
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
        this.window = Objects.requireNonNull(window, "窗口");
        this.guiGraphics = Objects.requireNonNull(guiGraphics, "绘制上下文");
        this.partialTick = partialTick;
        this.overlay = Objects.requireNonNull(overlay, "叠加层");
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
