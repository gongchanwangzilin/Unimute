package dev.unimute.host.builtin;

import java.util.List;
import net.minecraft.class_1041;
import net.minecraft.class_310;
import net.minecraft.class_332;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.client.gui.overlay.GuiOverlayManager;
import net.minecraftforge.client.gui.overlay.NamedGuiOverlay;

/**
 * 每帧的模组叠加层派发：原版 HUD 画完之后，把模组登记的叠加层按 id 顺序画一遍。
 *
 * <p><b>为什么需要它</b>：上游把 {@code ForgeGui} 装成 {@code Minecraft.gui}，派发就住在那个类的
 * {@code render} 里；我们既不换原版 HUD 的实现（那是重写，不是垫片），也不该去改 {@code Minecraft} 的字段。
 * 所以派发点放在 {@link InGameHudHook}——原版 {@code InGameHud#render} 的 HEAD——由这里构造
 * 一个 {@code ForgeGui} 并只跑它的「模组叠加层那一半」。
 *
 * <p>在此之前 {@code dispatchOverlays}/{@code new ForgeGui}/{@code GuiOverlayManager.init} 在
 * 产品里<b>零调用</b>：机器建好了、没有任何入口走到它（审计器抓不到的那一类「有回读无决策」）。
 *
 * <p>自证：第一帧落一行 {@code hud-dispatch first-frame …}，把叠加层条数、画了几条、取消几条写出来。
 * 只落一次——每帧一行会把日志冲垮，而「有没有派发」这个事实一帧就够证明。
 */
public final class HudDispatch {

    private static ForgeGui gui;
    private static boolean reported;

    private HudDispatch() {
    }

    /**
     * 原版 HUD 每帧调一次。处理器由注入引擎调用，因此必须是 public。
     *
     * <p>参数类型写成 {@code Object} 是有原因的：{@code InjectionWiring} 的
     * {@code HANDLER_CALLS} 要在注入之前按 public 解析这条成员，而那个类看不到 {@code net.minecraft}
     * （它只走自己的类加载面）。所以这里收 {@code Object} 再显式收窄——**收窄失败就抛**，
     * 不许静默跳过：那意味着注入点与处理器签名对不上，每帧都会少画一次而日志里什么都没有。
     *
     * @param graphics    原版刚画完的那块画布，实际类型必须是 {@code class_332}
     * @param partialTick 插值刻度
     */
    public static void render(Object graphics, float partialTick) {
        if (!(graphics instanceof class_332 canvas)) {
            throw new IllegalStateException("CLIENT_HUD_CANVAS_TYPE: HudDispatch#render 收到 "
                    + (graphics == null ? "null" : graphics.getClass().getName())
                    + "，注入点约定的是 class_332——注入签名与目标方法对不上");
        }
        class_310 minecraft = class_310.method_1551();
        if (gui == null || gui.getMinecraft() != minecraft) {
            gui = new ForgeGui(minecraft);
        }
        GuiOverlayManager.init();
        ForgeGui.Dispatch dispatch = gui.renderModOverlays(canvas, partialTick);
        if (!reported) {
            reported = true;
            List<NamedGuiOverlay> overlays = GuiOverlayManager.modOverlays();
            class_1041 window = minecraft.method_22683();
            System.out.println("hud-dispatch first-frame overlays=" + overlays.size()
                    + " drawn=" + dispatch.drawn() + " canceled=" + dispatch.canceled()
                    + " surface=" + window.method_4486() + "x" + window.method_4502());
        }
    }
}
