package net.minecraftforge.client.gui.overlay;

import net.minecraft.class_332;

/**
 * 一条 HUD 叠加层（对标 Forge 1.20.1 / 47.4.28 的 {@code net.minecraftforge.client.gui.overlay.IGuiOverlay}）。
 *
 * <p>上游原文（{@code forge-1.20.1-47.4.28-sources.jar}）：
 * <pre>
 * &#64;FunctionalInterface
 * public interface IGuiOverlay {
 *     void render(ForgeGui gui, GuiGraphics guiGraphics, float partialTick, int screenWidth, int screenHeight);
 * }
 * </pre>
 *
 * <p>语料在类级摸了它 14 次（模组把自己的 lambda 登记进 {@code RegisterGuiOverlaysEvent}），所以类型本身必须是
 * 真接口、必须带 {@code @FunctionalInterface}——模组写的是 lambda，少一条抽象方法就编不出字节码。
 */
@FunctionalInterface
public interface IGuiOverlay {

    void render(ForgeGui gui, class_332 guiGraphics, float partialTick, int screenWidth, int screenHeight);
}
