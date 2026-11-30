package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.class_2960;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.client.gui.overlay.IGuiOverlay;
import net.minecraftforge.client.gui.overlay.NamedGuiOverlay;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * HUD 派发的三条最小判据：订了能收到、取消后不画、没订时不发。
 *
 * <p>为什么不建窗口：{@code dispatchOverlays} 收的窗口与绘制上下文只在真正绘制时才被绘制体用到，
 * 这三条判据都在「派发顺序 / 取消语义 / 事件个数」上，给 null 就够，且不碰 GL。
 */
class HudOverlayDispatchTest {

    /** 记录调用顺序的绘制体。 */
    private static final class Recorder implements IGuiOverlay {

        private final List<String> calls;

        private final class_2960 id;

        Recorder(List<String> calls, class_2960 id) {
            this.calls = calls;
            this.id = id;
        }

        @Override
        public void render(ForgeGui gui, net.minecraft.class_332 guiGraphics, float partialTick, int screenWidth,
                int screenHeight) {
            calls.add("draw:" + id);
        }
    }

    /** 订阅者：记录事件，并按 needCancel 决定是否取消 Pre。 */
    public static final class Listener {

        final List<String> calls;

        final boolean cancelPre;

        Listener(List<String> calls, boolean cancelPre) {
            this.calls = calls;
            this.cancelPre = cancelPre;
        }

        @SubscribeEvent
        public void onPre(RenderGuiOverlayEvent.Pre event) {
            calls.add("pre:" + event.getOverlay().id());
            if (cancelPre) {
                event.setCanceled(true);
            }
        }

        @SubscribeEvent
        public void onPost(RenderGuiOverlayEvent.Post event) {
            calls.add("post:" + event.getOverlay().id());
        }
    }

    @AfterEach
    void resetBus() {
        EventDispatch.reset();
    }

    private static NamedGuiOverlay overlay(List<String> calls, String name) {
        class_2960 id = new class_2960(name);
        return new NamedGuiOverlay(id, new Recorder(calls, id));
    }

    @Test
    void subscribedListenerSeesPreAndPostAroundTheDraw() {
        List<String> calls = new ArrayList<>();
        Listener listener = new Listener(calls, false);
        EventDispatch.register(listener);
        NamedGuiOverlay hud = overlay(calls, "probe:hud");

        ForgeGui.Dispatch dispatch = ForgeGui.dispatchOverlays(null, List.of(hud), null, null, 0.0F, 320, 180);

        assertEquals(1, dispatch.drawn());
        assertEquals(0, dispatch.canceled());
        assertEquals(List.of("pre:probe:hud", "draw:probe:hud", "post:probe:hud"), calls);
    }

    @Test
    void cancelledPreSkipsTheDrawAndThePost() {
        List<String> calls = new ArrayList<>();
        Listener listener = new Listener(calls, true);
        EventDispatch.register(listener);
        NamedGuiOverlay hud = overlay(calls, "probe:hud");

        ForgeGui.Dispatch dispatch = ForgeGui.dispatchOverlays(null, List.of(hud), null, null, 0.0F, 320, 180);

        assertEquals(0, dispatch.drawn());
        assertEquals(1, dispatch.canceled());
        assertEquals(List.of("pre:probe:hud"), calls);
    }

    @Test
    void noOverlaysMeansNoEventObjectsAtAll() {
        List<String> calls = new ArrayList<>();
        EventDispatch.register(new Listener(calls, false));

        ForgeGui.Dispatch dispatch = ForgeGui.dispatchOverlays(null, List.of(), null, null, 0.0F, 320, 180);

        assertEquals(0, dispatch.drawn());
        assertEquals(0, dispatch.canceled());
        assertTrue(calls.isEmpty(), "没有叠加层时不许为「跑通」造一个空派发：" + calls);
    }

    @Test
    void registrationCarriesItsOwnIdNotTheAnchor() {
        RegisterGuiOverlaysEvent event = new RegisterGuiOverlaysEvent();
        class_2960 anchor = new class_2960("minecraft:player_health");
        event.registerAbove(anchor, "probe:hud", (gui, guiGraphics, partialTick, w, h) -> {});

        RegisterGuiOverlaysEvent.Registration registration = event.registrations().get(0);
        assertNotNull(registration.id(), "id 不许为空：装配层按 id 查表");
        assertEquals(new class_2960("probe:hud"), registration.id());
        assertFalse(registration.id().equals(anchor), "id 不许等于「它挂在谁旁边」");
        assertEquals(anchor, registration.relativeTo());
    }

    @Test
    void duplicateOverlayNameIsRejected() {
        RegisterGuiOverlaysEvent event = new RegisterGuiOverlaysEvent();
        event.registerAboveAll("probe:hud", (gui, guiGraphics, partialTick, w, h) -> {});
        assertThrows(IllegalStateException.class,
                () -> event.registerAboveAll("probe:hud", (gui, guiGraphics, partialTick, w, h) -> {}));
    }
}
