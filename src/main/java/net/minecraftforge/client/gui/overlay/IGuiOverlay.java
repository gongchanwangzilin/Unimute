package net.minecraftforge.client.gui.overlay;

import net.minecraft.class_332;

/**
 * 一段 HUD 叠加层的绘制体（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.client.gui.overlay.IGuiOverlay}）。
 *
 * <p>模组实现它、交给我们（{@code RegisterGuiOverlaysEvent.registerAbove(...)}），
 * 由加载器在每个帧里调 {@link #render}。参数与上游一致：{@code GuiGraphics}、部分刻、屏宽、屏高。
 */
@FunctionalInterface
public interface IGuiOverlay {

    /** 画自己。上游签名就是这四个参数、返回 {@code void}。 */
    void render(class_332 guiGraphics, float partialTick, int screenWidth, int screenHeight);
}
