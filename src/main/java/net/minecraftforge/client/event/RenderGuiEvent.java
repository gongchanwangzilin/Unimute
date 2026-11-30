package net.minecraftforge.client.event;

import java.util.Objects;
import net.minecraft.class_1041;
import net.minecraft.class_332;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;

/**
 * 画 HUD（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.client.event.RenderGuiEvent}）。
 *
 * <p>语料里 {@code getGuiGraphics()} 各出现 6 次（Pre / Post 各 6）——模组在 HUD 上叠加自绘内容。
 *
 * <p><b>可取消性照抄上游</b>：{@code Pre} 可取消（取消就整段 HUD 不画），{@code Post} 不可取消。
 * 给 Post 也标上会让模组的 {@code setCanceled(false)} 从「上游会抛」变成静默成功。
 *
 * <p>「某一段 HUD 之前/之后」是另一个类：{@link RenderGuiOverlayEvent}——模组按那个**类名**登记监听器，
 * 合到这里会让 {@code addListener(RenderGuiOverlayEvent.Pre.class, …)} 变成找不到类。
 */
public class RenderGuiEvent extends Event {

    private final class_1041 window;

    private final class_332 guiGraphics;

    private final float partialTick;

    public RenderGuiEvent(class_1041 window, class_332 guiGraphics, float partialTick) {
        this.window = Objects.requireNonNull(window, "窗口");
        this.guiGraphics = Objects.requireNonNull(guiGraphics, "绘制上下文");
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

    /** 原版画 HUD 之前。 */
    @Cancelable
    public static class Pre extends RenderGuiEvent {
        public Pre(class_1041 window, class_332 guiGraphics, float partialTick) {
            super(window, guiGraphics, partialTick);
        }
    }

    /** 原版画 HUD 之后。 */
    public static class Post extends RenderGuiEvent {
        public Post(class_1041 window, class_332 guiGraphics, float partialTick) {
            super(window, guiGraphics, partialTick);
        }
    }
}
